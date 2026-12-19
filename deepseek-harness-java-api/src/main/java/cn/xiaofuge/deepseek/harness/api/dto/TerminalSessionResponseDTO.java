package cn.xiaofuge.deepseek.harness.api.dto;

import java.time.Instant;

/**
 * 终端会话响应。
 *
 * @author luyan
 */
public record TerminalSessionResponseDTO(
        String sessionId,
        String name,
        String cwd,
        String status,
        Instant createdAt,
        Instant updatedAt,
        Integer exitCode,
        String lastMessage,
        int outputChars
) {
}
