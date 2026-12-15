package cn.xiaofuge.deepseek.harness.infrastructure.dao;

import java.time.Instant;

/**
 * {@code harness_session_header} 的一行（本仓库只用到其中四列）。
 *
 * @param sessionId 会话标识
 * @param createdAt 创建时间
 * @param cwd       会话工作目录
 * @param agentId   存进 {@code agent_preset} 列，恢复时按它匹配
 *
 * @author luyan
 */
public record SessionHeaderRow(
        String sessionId,
        Instant createdAt,
        String cwd,
        String agentId
) {
}
