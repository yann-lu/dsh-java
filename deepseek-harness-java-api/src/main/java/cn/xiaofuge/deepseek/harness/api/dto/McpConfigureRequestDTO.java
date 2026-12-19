package cn.xiaofuge.deepseek.harness.api.dto;

import java.util.List;

/**
 * 配置 MCP 服务器请求。
 */
public record McpConfigureRequestDTO(
        String name,
        String transport,
        String command,
        List<String> args,
        String url
) {
}
