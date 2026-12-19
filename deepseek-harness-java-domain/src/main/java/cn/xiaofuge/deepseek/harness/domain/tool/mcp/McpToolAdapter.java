package cn.xiaofuge.deepseek.harness.domain.tool.mcp;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;

import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 把远端 MCP 工具适配为宿主 ToolDefinition：统一命名 mcp__&lt;server&gt;__&lt;tool&gt;。
 */
public class McpToolAdapter implements ToolDefinition {

    private final String serverName;
    private final IMcpClient.McpToolDescriptor descriptor;
    private final IMcpClient client;
    private final long timeoutMs;

    public McpToolAdapter(String serverName, IMcpClient.McpToolDescriptor descriptor,
                          IMcpClient client, long timeoutMs) {
        this.serverName = serverName;
        this.descriptor = descriptor;
        this.client = client;
        this.timeoutMs = timeoutMs;
    }

    @Override
    public String name() {
        return "mcp__" + serverName + "__" + descriptor.name();
    }

    @Override
    public String description() {
        return descriptor.description() != null && !descriptor.description().isBlank()
                ? descriptor.description() : "MCP tool: " + descriptor.name();
    }

    @Override
    public Map<String, Object> parameters() {
        return descriptor.inputSchema() != null ? descriptor.inputSchema() : Map.of("type", "object");
    }

    @Override
    public ToolExecutionResult execute(Map<String, Object> args) {
        try {
            IMcpClient.McpToolResult result = client.callTool(descriptor.name(), args == null ? Map.of() : args)
                    .get(timeoutMs, TimeUnit.MILLISECONDS);
            String text = result.text();
            return result.isError()
                    ? ToolExecutionResult.fail(text, "MCP_TOOL_ERROR")
                    : ToolExecutionResult.ok(text);
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            return ToolExecutionResult.fail("MCP 调用失败: "
                    + (cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName()),
                    "MCP_CALL_FAILED");
        }
    }
}
