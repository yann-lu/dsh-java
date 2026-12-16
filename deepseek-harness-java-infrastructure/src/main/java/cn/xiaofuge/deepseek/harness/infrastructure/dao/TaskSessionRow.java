package cn.xiaofuge.deepseek.harness.infrastructure.dao;

import java.time.Instant;

/**
 * 写 {@code harness_session} 用的行（任务会话登记）。
 */
public record TaskSessionRow(
        String sessionId,
        String workspaceId,
        String profileCode,
        String executionMode,
        String resolvedModel,
        String status,
        Instant createdAt
) {
}
