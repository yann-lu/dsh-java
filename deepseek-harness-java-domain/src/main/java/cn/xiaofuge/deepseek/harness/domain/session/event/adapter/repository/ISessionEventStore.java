package cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository;

import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;

import java.util.List;

/**
 * 会话事件存储端口（六边形的"里侧"）。
 *
 * <p>Stage 03 只有 InMemory 实现，验证接口形状；第 07 站换成 JDBC
 * （对应 harness_session_event_log 表，UNIQUE(session_id, seq) 约束给全序+幂等+增量拉取）。
 * 领域服务只依赖本接口，不认识任何数据库。</p>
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

    /** 会话头列表（未来列表页用；Stage 03 先返回 sessionId 集合）。 */
    List<String> listHeaders();
}
