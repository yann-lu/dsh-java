#!/usr/bin/env python3
"""本地 mock LLM：一个假的 OpenAI 兼容流式接口，用来在没有真实模型配额时验收 Agent 链路。

为什么要它：第 04 站的验收重点是「模型要工具 → 系统执行 → 结果回填 → 模型继续」，
这条链路的正确性与模型聪不聪明无关。用 mock 可以把模型变成可编程的剧本，
专测那些真模型很难稳定复现的分支（工具不存在、参数非法）。

它按最后一条用户消息里的关键词切换剧本，方便用 curl 逐个打四条路径：

    读取 /tmp/x.txt        → 调 fs_read
    用 shell 执行 pwd      → 调 shell_execute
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
    """按关键词挑一个剧本，返回 (name, arguments_json_string)。"""
    if "不存在" in user_text:
        return "fs_delete_everything", '{"path": "/"}'
    if "非法" in user_text or "坏参数" in user_text:
        return "fs_read", '{"path": '  # 故意残缺的 JSON
    if "shell" in user_text or "pwd" in user_text:
        return "shell_execute", '{"command": "pwd"}'
    return "fs_read", '{"path": "/tmp/dsh-learn.txt"}'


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
        has_tool_result = any(m.get("role") == "tool" for m in messages)
        user_text = ""
        for message in reversed(messages):
            if message.get("role") == "user":
                content = message.get("content")
                user_text = content if isinstance(content, str) else json.dumps(content, ensure_ascii=False)
                break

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

        if has_tools and not has_tool_result:
            # 第一次：模型决定调工具。参数故意分两帧发，顺带验证 BlockAssembler 的增量拼接
            name, arguments = pick_tool_call(user_text)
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
            # 第二次（或没给工具）：看到工具结果后给最终答复
            tool_output = ""
            for message in reversed(messages):
                if message.get("role") == "tool":
                    tool_output = str(message.get("content", ""))[:200]
                    break
            text = (f"根据工具结果，我看到：{tool_output}" if tool_output
                    else "你好，我是本地 mock 模型，没有真实推理能力。")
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
