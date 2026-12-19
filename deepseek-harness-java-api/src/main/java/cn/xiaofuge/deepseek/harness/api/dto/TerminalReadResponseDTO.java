package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 终端输出读取响应。
 *
 * @author luyan
 */
public record TerminalReadResponseDTO(
        String sessionId,
        String content,
        boolean truncated,
        String status,
        Integer exitCode
) {
}
