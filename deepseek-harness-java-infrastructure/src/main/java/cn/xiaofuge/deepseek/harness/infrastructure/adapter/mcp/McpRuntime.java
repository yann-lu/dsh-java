package cn.xiaofuge.deepseek.harness.infrastructure.adapter.mcp;

import cn.xiaofuge.deepseek.harness.domain.tool.mcp.IMcpClient;
import cn.xiaofuge.deepseek.harness.domain.tool.mcp.McpServerConfig;

/**
 * MCP 运行时：按传输类型创建客户端（stdio → StdioMcpClient，sse/streamable-http → HttpMcpClient）。
 */
public class McpRuntime {

    private static final long DEFAULT_CALL_TIMEOUT_MS = 60_000L;

    public IMcpClient createClient(McpServerConfig config) {
        if ("stdio".equals(config.transport())) {
            return new StdioMcpClient(config.command(), config.args(), config.env(),
                    config.cwd(), DEFAULT_CALL_TIMEOUT_MS);
        }
        return new HttpMcpClient(config.transport(), config.url(), config.headers(), DEFAULT_CALL_TIMEOUT_MS);
    }
}
