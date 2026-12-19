package cn.xiaofuge.deepseek.harness.api.dto;

import java.time.Instant;

/**
 * 终端命令结果响应。
 *
 * @author luyan
 */
public record TerminalSendResponseDTO(
        String sessionId,
        String command,
        String output,
        boolean completed,
        boolean truncated,
        String status,
        Integer exitCode,
        long durationMs,
        Instant completedAt
) {
}
