package cn.xiaofuge.deepseek.harness.domain.session.event.model.entity;

import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.AssistantChunkPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.AssistantMessagePayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.PlanModeChangePayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceEventType;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceIntent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TodoWritePayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolCallPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolResultPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TurnEndReason;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.UserMessagePayload;
import java.time.Instant;

public sealed interface SessionEvent permits
    SessionEvent.TurnStart,
    SessionEvent.TurnEnd,
    SessionEvent.StepStart,
    SessionEvent.StepEnd,
    SessionEvent.UserMessage,
    SessionEvent.AssistantChunk,
    SessionEvent.AssistantMessage,
    SessionEvent.ToolCall,
    SessionEvent.ToolResult,
    SessionEvent.PlanModeChange,
    SessionEvent.TodoWrite,
    SessionEvent.Generic
{

    long seq();

    Instant time();

    SessionEventType type();

    /**
     * 该事件是否进入对话呈现面（供 SurfaceProjector 过滤）。
     * <p>默认按事件类型判定；Generic 等内部事件直接返回 false。</p>
     */
    default boolean isSurfaceEvent() {
        return SurfaceEventType.isSurfaceEventType(type());
    }

    /**
     * 渲染意图（如何显示）。只有 surface 事件才有意义，默认 null 表示"常规追加渲染"。
     */
    default SurfaceIntent surfaceIntent() {
        return null;
    }


    /**
     * TurnStart 定义当前模块中的record契约与职责。
     */
    record TurnStart(long seq, Instant time) implements SessionEvent {
        @Override public SessionEventType type() {
            return SessionEventType.TURN_START;
        }
    }

    /**
     * TurnEnd 定义当前模块中的record契约与职责。
     */
    record TurnEnd(long seq, Instant time, TurnEndReason reason) implements SessionEvent {
        @Override public SessionEventType type() { return SessionEventType.TURN_END; }
    }

    /**
       * StepStart 定义当前模块中的record契约与职责。
       */
    record StepStart(long seq, Instant time, long turn, long step) implements SessionEvent {
        @Override public SessionEventType type() { return SessionEventType.STEP_START; }
    }

    /**
     * StepEnd 定义当前模块中的record契约与职责。
     */
    record StepEnd(long seq, Instant time, long turn, long step) implements SessionEvent {
        @Override public SessionEventType type() { return SessionEventType.STEP_END; }
    }

    /**
        * UserMessage 定义当前模块中的record契约与职责。
        */
    record UserMessage(
        long seq, Instant time,
        UserMessagePayload data,
        SurfaceIntent surfaceIntent
    ) implements SessionEvent {
        @Override public SessionEventType type() { return SessionEventType.USER_MESSAGE; }
    }

    /**
     * AssistantChunk 定义当前模块中的record契约与职责。
     */
    record AssistantChunk(
        long seq, Instant time,
        AssistantChunkPayload data
    ) implements SessionEvent {
        @Override public SessionEventType type() { return SessionEventType.ASSISTANT_CHUNK; }
    }

    /**
     * AssistantMessage 定义当前模块中的record契约与职责。
     */
    record AssistantMessage(
        long seq, Instant time,
        AssistantMessagePayload data,
        SurfaceIntent surfaceIntent
    ) implements SessionEvent {
        @Override public SessionEventType type() { return SessionEventType.ASSISTANT_MESSAGE; }
    }

    /**
     * 模型请求一次工具调用（ReAct 的 Act 起点）。
     * <p>不是 surface 事件：它不直接进对话气泡，靠后面的 ToolResult 体现。</p>
     */
    record ToolCall(
        long seq, Instant time,
        ToolCallPayload data
    ) implements SessionEvent {
        @Override public SessionEventType type() { return SessionEventType.TOOL_CALL; }
    }

    /**
     * 工具执行完毕（ReAct 的 Observe）。
     * <p>是 surface 事件：界面上要能看到「调了什么、结果是什么」。</p>
     */
    record ToolResult(
        long seq, Instant time,
        ToolResultPayload data,
        SurfaceIntent surfaceIntent
    ) implements SessionEvent {
        @Override public SessionEventType type() { return SessionEventType.TOOL_RESULT; }
    }

    /** 计划模式变更事件（第 12 站；不进入呈现面）。 */
    record PlanModeChange(
        long seq, Instant time,
        PlanModeChangePayload data
    ) implements SessionEvent {
        @Override public SessionEventType type() { return SessionEventType.PLAN_MODE_CHANGE; }
    }

    /** 待办列表写入事件（第 12 站；每次写入覆盖之前的列表）。 */
    record TodoWrite(
        long seq, Instant time,
        TodoWritePayload data
    ) implements SessionEvent {
        @Override public SessionEventType type() { return SessionEventType.TODO_WRITE; }
    }

    /**
     * Generic 表示Generic。
     */
    record Generic(
        long seq, Instant time,
        SessionEventType type,
        String payload
    ) implements SessionEvent {
        @Override
        public boolean isSurfaceEvent() {
            return false;
        }
    }
}
