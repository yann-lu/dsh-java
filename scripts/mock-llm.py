#!/usr/bin/env python3
"""本地 mock LLM：一个假的 OpenAI 兼容流式接口，用来在没有真实模型配额时验收 Agent 链路。

为什么要它：第 04 站的验收重点是「模型要工具 → 系统执行 → 结果回填 → 模型继续」，
这条链路的正确性与模型聪不聪明无关。用 mock 可以把模型变成可编程的剧本，
专测那些真模型很难稳定复现的分支（工具不存在、参数非法）。

它按最后一条用户消息里的关键词切换剧本，方便用 curl 逐个打四条路径：

    读取 /tmp/x.txt        → 调 fs_read
    用 shell 执行 pwd      → 调 shell_execute
    越界执行               → 调 shell_execute（cd / && ls，验沙箱拦截）
    写文件                 → 调 fs_write（验审批 + 工作区边界）
    调个不存在的工具        → 调 fs_delete_everything（验 TOOL_NOT_FOUND）
    试试非法参数            → 给 fs_read 传半个 JSON（验 INVALID_ARGS）

第二轮（上下文里已有 role=tool）统一回一句"根据工具结果……"，模拟模型的观察后答复。

用法：
    python3 scripts/mock-llm.py                 # 监听 3500
    python3 scripts/mock-llm.py --port 3501     # 换端口
    LLM_BASE_URL=http://127.0.0.1:3500/v1 java -jar ... --server.port=8091
"""

import argparse
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def sse(obj):
    return "data: " + json.dumps(obj, ensure_ascii=False) + "\n\n"


def pick_tool_call(user_text):
    """按关键词挑一个剧本，返回 (name, arguments_json_string)；没有关键词则返回 None（纯聊天）。"""
    if "不存在" in user_text:
        return "fs_delete_everything", '{"path": "/"}'
    if "非法" in user_text or "坏参数" in user_text:
        return "fs_read", '{"path": '  # 故意残缺的 JSON
    if "越界" in user_text:
        return "shell_execute", '{"command": "cd / && ls"}'
    if "shell" in user_text or "pwd" in user_text:
        return "shell_execute", '{"command": "pwd"}'
    if "写文件" in user_text:
        return "fs_write", '{"path": "dsh-write.txt", "content": "hello"}'
    if "读" in user_text or "总结" in user_text:
        return "fs_read", '{"path": "/tmp/dsh-learn.txt"}'
    return None


class Handler(BaseHTTPRequestHandler):
    server_version = "MockLLM/1.0"

    def log_message(self, fmt, *args):  # 静音，别把终端刷满
        pass

    def do_POST(self):
        length = int(self.headers.get("Content-Length", 0))
        raw = self.rfile.read(length) or b"{}"
        try:
            body = json.loads(raw)
        except json.JSONDecodeError:
            body = {}

        messages = body.get("messages", [])
        has_tools = bool(body.get("tools"))

        # 只看「本轮」：最后一条 user 消息之后的消息。
        # 否则多轮对话里上一轮遗留的 role=tool 会让这一轮被误判成「工具已回填」，
        # mock 就永远不会再调工具了。
        last_user = -1
        for i, m in enumerate(messages):
            if m.get("role") == "user":
                last_user = i
        current_turn = messages[last_user + 1:] if last_user >= 0 else messages
        has_tool_result = any(m.get("role") == "tool" for m in current_turn)

        user_text = ""
        if last_user >= 0:
            content = messages[last_user].get("content")
            user_text = content if isinstance(content, str) else json.dumps(content, ensure_ascii=False)

        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Cache-Control", "no-cache")
        self.end_headers()

        base = {"id": "mock-1", "object": "chat.completion.chunk",
                "model": body.get("model", "mock-model")}

        def send(delta, finish=None):
            chunk = dict(base, choices=[{"index": 0, "delta": delta, "finish_reason": finish}])
            self.wfile.write(sse(chunk).encode("utf-8"))
            self.wfile.flush()

        tool_call = pick_tool_call(user_text) if has_tools and not has_tool_result else None

        if tool_call is not None:
            # 第一次：模型决定调工具。参数故意分两帧发，顺带验证 BlockAssembler 的增量拼接
            name, arguments = tool_call
            call_id = "call_mock_1"
            send({"role": "assistant", "tool_calls": [{
                "index": 0, "id": call_id, "type": "function",
                "function": {"name": name, "arguments": ""},
            }]})
            half = len(arguments) // 2
            send({"tool_calls": [{"index": 0, "function": {"arguments": arguments[:half]}}]})
            send({"tool_calls": [{"index": 0, "function": {"arguments": arguments[half:]}}]})
            send({}, "tool_calls")
        else:
            # 第二次（或没给工具）：看到工具结果后给最终答复。
            # 把「我收到了几条历史」也说出来——这是验收多轮复用的关键证据：
            # 如果历史没带上，这里会明显小于预期。
            tool_output = ""
            for message in reversed(current_turn):
                if message.get("role") == "tool":
                    tool_output = str(message.get("content", ""))[:200]
                    break

            user_count = sum(1 for m in messages if m.get("role") == "user")
            prior = [str(m.get("content")) for i, m in enumerate(messages)
                     if m.get("role") == "user" and i != last_user]

            if tool_output:
                text = f"根据工具结果，我看到：{tool_output}"
            elif user_count > 1:
                text = (f"我记得你之前说过：{' / '.join(prior)}"
                        f"；这次是第 {user_count} 句。")
            else:
                text = "你好，我是本地 mock 模型，没有真实推理能力。"
            for char in text:
                send({"content": char})
            send({}, "stop")

        self.wfile.write(b"data: [DONE]\n\n")
        self.wfile.flush()


def main():
    parser = argparse.ArgumentParser(description="本地 mock LLM（OpenAI 兼容流式）")
    parser.add_argument("--port", type=int, default=3500, help="监听端口，默认 3500")
    parser.add_argument("--host", default="127.0.0.1", help="监听地址，默认本机")
    args = parser.parse_args()

    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print(f"mock LLM 已启动: http://{args.host}:{args.port}/v1  (Ctrl-C 退出)", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n已停止", flush=True)


if __name__ == "__main__":
    main()
