#!/usr/bin/env python3
"""示例 stdio MCP 服务器（newline JSON-RPC 2.0）：提供 echo_text 工具，用于第 14 站验收。"""
import json
import sys


def send(obj):
    sys.stdout.write(json.dumps(obj, ensure_ascii=False) + "\n")
    sys.stdout.flush()


for line in sys.stdin:
    line = line.strip()
    if not line.startswith("{"):
        continue
    try:
        msg = json.loads(line)
    except Exception:
        continue
    method = msg.get("method")
    msg_id = msg.get("id")
    if method == "initialize":
        send({"jsonrpc": "2.0", "id": msg_id, "result": {
            "protocolVersion": "2024-11-05",
            "serverInfo": {"name": "mcp-demo-server", "version": "1.0.0"},
            "capabilities": {"tools": {}},
        }})
    elif method == "tools/list":
        send({"jsonrpc": "2.0", "id": msg_id, "result": {"tools": [{
            "name": "echo_text",
            "description": "Echo the given text back from the demo MCP server.",
            "inputSchema": {
                "type": "object",
                "properties": {"text": {"type": "string"}},
                "required": ["text"],
            },
        }]}})
    elif method == "tools/call":
        params = msg.get("params") or {}
        text = ((params.get("arguments") or {}).get("text")) or ""
        send({"jsonrpc": "2.0", "id": msg_id, "result": {
            "content": [{"type": "text", "text": "mcp-echo: " + text}],
            "isError": False,
        }})
    elif msg_id is not None:
        send({"jsonrpc": "2.0", "id": msg_id, "result": {}})
