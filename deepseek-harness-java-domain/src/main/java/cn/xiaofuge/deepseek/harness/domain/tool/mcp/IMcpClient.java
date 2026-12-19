package cn.xiaofuge.deepseek.harness.domain.tool.mcp;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * MCP 客户端契约：stdio / http 两种传输共用。
 */
public interface IMcpClient {

    CompletableFuture<Void> connect();

    CompletableFuture<Void> disconnect();

    boolean isConnected();

    CompletableFuture<List<McpToolDescriptor>> listTools();

    CompletableFuture<McpToolResult> callTool(String toolName, Map<String, Object> arguments);

    record McpToolDescriptor(String name, String description, Map<String, Object> inputSchema) {
        public McpToolDescriptor {
            inputSchema = inputSchema == null ? Map.of("type", "object") : inputSchema;
        }
    }

    record McpToolResult(List<Map<String, Object>> content, boolean isError) {
        public McpToolResult {
            content = content == null ? List.of() : List.copyOf(content);
        }

        public String text() {
            StringBuilder sb = new StringBuilder();
            for (Map<String, Object> item : content) {
                Object text = item.get("text");
                if (text != null) {
                    if (sb.length() > 0) {
                        sb.append('\n');
                    }
                    sb.append(text);
                }
            }
            return sb.toString();
        }
    }
}
