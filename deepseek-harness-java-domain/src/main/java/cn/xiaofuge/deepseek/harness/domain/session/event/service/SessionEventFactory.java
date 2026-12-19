package cn.xiaofuge.deepseek.harness.domain.session.event.service;

import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.TokenUsage;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.AssistantChunkPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.AssistantMessagePayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.PlanModeChangePayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceIntent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceOp;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TodoItemPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TodoWritePayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolCallPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolResultPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TurnEndReason;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.UserMessagePayload;
import java.time.Instant;
import java.util.List;

/**
 * 会话事件工厂：统一构造事件，调用方不手写 time / surfaceIntent。
 *
 * <p>关键约定：这里造出来的事件 <b>seq 一律填 0</b>——seq 是"在这条会话流里的位置"，
 * 只有 SessionLog（内存 WAL）追加时才知道，由它统一分配并重建事件。
 * 这样避免两个调用方各自算 seq 撞号（roadmap 常见坑：seq 必须单线程递增）。</p>
 */
public final class SessionEventFactory {

    private SessionEventFactory() {
    }

    private static Instant now() {
        return Instant.now();
    }

    // ── 轮 / 步边界 ────────────────────────────────────────────────

    public static SessionEvent.TurnStart turnStart() {
        return new SessionEvent.TurnStart(0, now());
    }

    public static SessionEvent.TurnEnd turnEnd(TurnEndReason reason) {
        return new SessionEvent.TurnEnd(0, now(), reason);
    }

    public static SessionEvent.StepStart stepStart(long turn, long step) {
        return new SessionEvent.StepStart(0, now(), turn, step);
    }

    public static SessionEvent.StepEnd stepEnd(long turn, long step) {
        return new SessionEvent.StepEnd(0, now(), turn, step);
    }

    // ── 消息 ──────────────────────────────────────────────────────

    public static SessionEvent.UserMessage userMessage(long turn, long step, Message message) {
        return new SessionEvent.UserMessage(0, now(),
                new UserMessagePayload(turn, step, message),
                new SurfaceIntent(SurfaceOp.append(), null));
    }

    /** 流式增量。kind: "text-delta"（正文）/ "reasoning-delta"（思考过程），取值对齐原版。 */
    public static SessionEvent.AssistantChunk assistantChunk(long turn, long step, String chunk, String kind) {
        return new SessionEvent.AssistantChunk(0, now(),
                new AssistantChunkPayload(turn, step, chunk, kind));
    }

    public static SessionEvent.AssistantMessage assistantMessage(long turn, long step,
                                                                 Message message, TokenUsage usage) {
        return new SessionEvent.AssistantMessage(0, now(),
                new AssistantMessagePayload(turn, step, message, usage),
                new SurfaceIntent(SurfaceOp.append(), null));
    }

    // ── 工具调用 ──────────────────────────────────────────────────

    public static SessionEvent.ToolCall toolCall(long turn, long step,
                                                 String callId, String name, String arguments) {
        return new SessionEvent.ToolCall(0, now(),
                new ToolCallPayload(turn, step, callId, name, arguments));
    }

    public static SessionEvent.ToolResult toolResult(long turn, long step,
                                                     String callId, String name,
                                                     boolean error, String content, long durationMs) {
        return new SessionEvent.ToolResult(0, now(),
                new ToolResultPayload(turn, step, callId, name, error, content, durationMs),
                new SurfaceIntent(SurfaceOp.append(), null));
    }

    // ── 通用事件（Agent 生命周期等内部事实，不进入呈现面）─────────────

    public static SessionEvent.Generic generic(SessionEventType type, String payload) {
        return new SessionEvent.Generic(0, now(), type, payload);
    }

    // ── 计划模式 / 待办（第 12 站）────────────────────────────────

    public static SessionEvent.PlanModeChange planModeEnter() {
        return new SessionEvent.PlanModeChange(0, now(), new PlanModeChangePayload("enter", null));
    }

    public static SessionEvent.PlanModeChange planModeExit(String plan) {
        return new SessionEvent.PlanModeChange(0, now(), new PlanModeChangePayload("exit", plan));
    }

    public static SessionEvent.TodoWrite todoWrite(List<TodoItemPayload> todos) {
        return new SessionEvent.TodoWrite(0, now(), new TodoWritePayload(todos));
    }

    /**
     * 上下文压缩摘要（第 07 站）。
     *
     * @param summary          摘要正文
     * @param coversThroughSeq 本次压缩覆盖到的最大事件 seq（回放时这段事件由摘要替代）
     */
    public static SessionEvent.Generic compaction(String summary, long coversThroughSeq) {
        return generic(SessionEventType.SESSION_COMPACT,
                cn.xiaofuge.deepseek.harness.domain.agent.service.compaction.CompactionPayload
                        .encode(summary, coversThroughSeq));
    }
}
