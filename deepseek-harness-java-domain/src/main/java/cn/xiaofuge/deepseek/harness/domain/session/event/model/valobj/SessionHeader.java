package cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj;

import java.nio.file.Path;
import java.time.Instant;

/**
 * 会话头：列表页和「按 agentId 恢复」用的热行，不碰事件大表。
 *
 * <p>对应表 {@code harness_session_header}。只留本站用得到的字段：
 * sessionId、agentId（存进 {@code agent_preset} 列）、cwd、createdAt。
 * 原版还有 version 乐观锁、parent_session、delegation_depth 等——多用户/子代理场景才会用到。</p>
 *
 * @author luyan
 */
public record SessionHeader(String sessionId, String agentId, String cwd, Instant createdAt) {

    public SessionHeader {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must be non-blank");
        }
        createdAt = createdAt == null ? Instant.now() : createdAt;
    }

    public SessionHeader withCwd(Path newCwd) {
        return new SessionHeader(sessionId, agentId, newCwd == null ? null : newCwd.toString(), createdAt);
    }
}
