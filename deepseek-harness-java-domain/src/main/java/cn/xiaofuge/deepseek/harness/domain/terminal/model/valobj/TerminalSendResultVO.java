package cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj;

import java.time.Instant;

/**
 * 发送命令后的结果。
 *
 * @author luyan
 */
public record TerminalSendResultVO(
        String sessionId,
        String command,
        String output,
        boolean completed,
        boolean truncated,
        TerminalSessionStatus status,
        Integer exitCode,
        long durationMs,
        Instant completedAt
) {
}
