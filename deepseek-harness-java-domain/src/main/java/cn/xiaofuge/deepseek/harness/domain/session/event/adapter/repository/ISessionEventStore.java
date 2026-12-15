package cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository;

import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionHeader;

import java.util.List;
import java.util.Optional;

/**
 * 会话事件存储端口（六边形的"里侧"）。
 *
 * <p>第 03 站只有内存实现，验证接口形状；第 07 站换成 JDBC
 * （对应 {@code harness_session_event_log} 表，{@code UNIQUE(session_id, seq)}
 * 约束给全序 + 幂等 + 增量拉取）。领域服务只依赖本接口，不认识任何数据库。</p>
 *
 * <p>第 07 站加了会话头（{@code harness_session_header}）的读写：
 * 「按 agentId 恢复」必须先从热表找到最近一次会话，再去事件表回放——
 * 不能扫事件大表找 agentId，那会随历史线性变慢。</p>
 *
 * @author luyan
 */
public interface ISessionEventStore {

    /** 追加事件（已分配 seq 的）。 */
    void append(String sessionId, SessionEvent event);

    /** 批量追加（流式 chunk 合批落库）。 */
    void appendBatch(String sessionId, List<SessionEvent> events);

    /** 读全量（会话恢复用：按 seq 升序）。 */
    List<SessionEvent> readAll(String sessionId);

    /** 增量读：取 seq 严格大于 afterSeq 的事件（断线重连/增量拉取用）。 */
    List<SessionEvent> readAfter(String sessionId, long afterSeq);

    /** 会话 id 列表（旧调试入口用；新代码请用 {@link #listSessionHeaders(int)}）。 */
    List<String> listHeaders();

    // ── 会话头（第 07 站）──────────────────────────────────────

    /** 写入/更新会话头（同 sessionId 覆盖）。 */
    void saveHeader(SessionHeader header);

    Optional<SessionHeader> findHeader(String sessionId);

    /** 按 agentId 找最近创建的会话：恢复入口。 */
    Optional<SessionHeader> findLatestHeaderByAgent(String agentId);

    /** 最近的会话头（按 createdAt 倒序）。 */
    List<SessionHeader> listSessionHeaders(int limit);
}
