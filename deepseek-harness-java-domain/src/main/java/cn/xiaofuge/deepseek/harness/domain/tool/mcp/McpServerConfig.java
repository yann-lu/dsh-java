package cn.xiaofuge.deepseek.harness.domain.tool.mcp;

import java.util.List;
import java.util.Map;

/**
 * MCP 服务器配置（stdio / sse / streamable-http）。
 */
public record McpServerConfig(
        String name,
        String command,
        List<String> args,
        Map<String, String> env,
        String cwd,
        String transport,
        String url,
        Map<String, String> headers
) {
    public McpServerConfig {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("MCP server name must not be blank");
        }
        args = args == null ? List.of() : List.copyOf(args);
        env = env == null ? Map.of() : Map.copyOf(env);
        headers = headers == null ? Map.of() : Map.copyOf(headers);
        transport = normalizeTransport(transport);
        if ("stdio".equals(transport) && (command == null || command.isBlank())) {
            throw new IllegalArgumentException("stdio MCP transport requires command");
        }
        if (!"stdio".equals(transport) && (url == null || url.isBlank())) {
            throw new IllegalArgumentException(transport + " MCP transport requires url");
        }
    }

    public static McpServerConfig stdio(String name, String command, List<String> args) {
        return new McpServerConfig(name, command, args, Map.of(), null, "stdio", null, Map.of());
    }

    public static McpServerConfig http(String name, String url) {
        return new McpServerConfig(name, null, List.of(), Map.of(), null, "streamable-http", url, Map.of());
    }

    private static String normalizeTransport(String transport) {
        String value = transport == null || transport.isBlank() ? "stdio" : transport.trim().toLowerCase();
        return switch (value) {
            case "stdio" -> "stdio";
            case "sse" -> "sse";
            case "http", "streamable-http", "streamable_http" -> "streamable-http";
            default -> throw new IllegalArgumentException("unsupported MCP transport: " + transport);
        };
    }
}
