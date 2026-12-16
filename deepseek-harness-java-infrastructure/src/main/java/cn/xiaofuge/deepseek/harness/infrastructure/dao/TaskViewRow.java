package cn.xiaofuge.deepseek.harness.infrastructure.dao;

import java.time.Instant;

/**
 * 读任务时 JOIN 两张表的结果行。
 *
 * <p>status 从 {@code harness_session} 取（唯一权威），profile/workspace 也在会话表；
 * prompt / enabledTools / submittedAt 在任务表。</p>
 */
public record TaskViewRow(
        String taskId,
        String sessionId,
        String prompt,
        String enabledToolsJson,
        String status,
        Instant submittedAt,
        String profileCode,
        String workspaceId
) {
}
