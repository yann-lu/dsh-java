package cn.xiaofuge.deepseek.harness.domain.session.event.model.entity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 会话事件日志（内存 WAL，Write-Ahead Log 式的追加流）。
 *
 * <p>为什么是"追加式"：会话的真相是"发生过什么"，不是"现在是什么"。
 * 事件一旦写入不可修改；当前状态（消息列表、UI 渲染）都是事件流的<b>投影</b>。
 * 所以这里只有 append，没有 update/delete。</p>
 *
 * <p>seq 分配的唯一权威：{@link #append} 在锁内取 `lastSeq + 1`，
 * 用给定的 seq 重建事件（工厂造的事件 seq 恒为 0，见 SessionEventFactory 注释）。
 * 单把锁保证"读-改-写"原子，避免并发下两事件同号。</p>
 *
 * <p>Stage 03 只在内存里；第 07 站由 PersistingSessionLog 覆写 append 做异步落库，
 * 本类保持"内存追加"语义不变。</p>
 */
public class SessionLog {

    private final String sessionId;
    private final List<SessionEvent> events = new ArrayList<>();
    private long lastSeq = 0;

    public SessionLog(String sessionId) {
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
    }

    public String sessionId() {
        return sessionId;
    }

    /**
     * 追加事件并分配 seq（从 1 开始单调递增）。
     *
     * @return 带真实 seq 的事件（调用方应使用返回值，而不是传入的对象）
     */
    public synchronized SessionEvent append(SessionEvent event) {
        long seq = ++lastSeq;
        SessionEvent withSeq = withSeq(event, seq);
        events.add(withSeq);
        return withSeq;
    }

    /**
     * 批量追加（一个批次内连续 seq）：流式 chunk 攒批落库时用，减少锁竞争。
     */
    public synchronized List<SessionEvent> appendBatch(List<SessionEvent> batch) {
        List<SessionEvent> appended = new ArrayList<>(batch.size());
        for (SessionEvent event : batch) {
            appended.add(append(event));
        }
        return appended;
    }

    /** 全量事件快照（返回不可变副本，防外部改动内部列表）。 */
    public synchronized List<SessionEvent> events() {
        return List.copyOf(events);
    }

    public synchronized int size() {
        return events.size();
    }

    public synchronized long lastSeq() {
        return lastSeq;
    }

    /**
     * 从已持久化的事件恢复日志（第 07 站会话恢复用）：按 seq 顺序装载，不重排。
     */
    public synchronized void restore(List<SessionEvent> persisted) {
        events.clear();
        events.addAll(persisted);
        lastSeq = persisted.isEmpty() ? 0 : persisted.get(persisted.size() - 1).seq();
    }

    /**
     * 用真实 seq 重建事件——record 不可变，只能按类型重新构造一次。
     * 这是事件溯源里"seq 由日志分配"的代价：多一次对象拷贝，换调用方无需关心序号。
     *
     * <p>注意：Java 17 不支持 switch 模式匹配（那是 21 的语法），这里用 instanceof 链。</p>
     */
    private static SessionEvent withSeq(SessionEvent event, long seq) {
        Instant time = event.time();
        if (event instanceof SessionEvent.TurnStart) {
            return new SessionEvent.TurnStart(seq, time);
        }
        if (event instanceof SessionEvent.TurnEnd e) {
            return new SessionEvent.TurnEnd(seq, time, e.reason());
        }
        if (event instanceof SessionEvent.StepStart e) {
            return new SessionEvent.StepStart(seq, time, e.turn(), e.step());
        }
        if (event instanceof SessionEvent.StepEnd e) {
            return new SessionEvent.StepEnd(seq, time, e.turn(), e.step());
        }
        if (event instanceof SessionEvent.UserMessage e) {
            return new SessionEvent.UserMessage(seq, time, e.data(), e.surfaceIntent());
        }
        if (event instanceof SessionEvent.AssistantChunk e) {
            return new SessionEvent.AssistantChunk(seq, time, e.data());
        }
        if (event instanceof SessionEvent.AssistantMessage e) {
            return new SessionEvent.AssistantMessage(seq, time, e.data(), e.surfaceIntent());
        }
        if (event instanceof SessionEvent.ToolCall e) {
            return new SessionEvent.ToolCall(seq, time, e.data());
        }
        if (event instanceof SessionEvent.ToolResult e) {
            return new SessionEvent.ToolResult(seq, time, e.data(), e.surfaceIntent());
        }
        if (event instanceof SessionEvent.PlanModeChange e) {
            return new SessionEvent.PlanModeChange(seq, time, e.data());
        }
        if (event instanceof SessionEvent.TodoWrite e) {
            return new SessionEvent.TodoWrite(seq, time, e.data());
        }
        if (event instanceof SessionEvent.Generic e) {
            return new SessionEvent.Generic(seq, time, e.type(), e.payload());
        }
        throw new IllegalArgumentException("Unknown SessionEvent variant: " + event.getClass().getName());
    }
}
