package cn.xiaofuge.deepseek.harness.infrastructure.dao;

import java.time.Instant;

/**
 * 写 {@code harness_task} 用的行。
 */
public record TaskRow(
        String taskId,
        String sessionId,
        String prompt,
        String enabledToolsJson,
        String status,
        Instant submittedAt
) {
}
