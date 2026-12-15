package cn.xiaofuge.deepseek.harness.domain.session.event.service;

import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.TokenUsage;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolCallBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.AssistantChunkPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.AssistantMessagePayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceIntent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceOp;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolCallPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolResultPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TurnEndReason;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.UserMessagePayload;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 事件 JSON 编解码：每一种变体都必须能「写出去、读回来、关键字段不变」。
 *
 * <p>这是持久化正确性的地基——如果某类事件解码后丢了字段，重启恢复出来的对话就是错的，
 * 而且往往表现为模型「答非所问」，很难联想到是编解码的问题。</p>
 */
class SessionEventCodecTest {

    private static final Instant TIME = Instant.ofEpochMilli(1_734_100_000_000L);

    @Test
    void roundTrip_userMessage_preservesMessageAndSurface() {
        Message message = Message.createUser(
                List.of(new TextBlock("记住我叫小鲁")), new MessageSource.UserResources());
        SessionEvent original = new SessionEvent.UserMessage(7, TIME,
                new UserMessagePayload(2, 1, message),
                new SurfaceIntent(new SurfaceOp.Append(), null));

        SessionEvent decoded = SessionEventCodec.decode(SessionEventCodec.encode(original));

        SessionEvent.UserMessage got = assertInstanceOf(SessionEvent.UserMessage.class, decoded);
        assertEquals(7, got.seq());
        assertEquals(TIME, got.time());
        assertEquals(SessionEventType.USER_MESSAGE, got.type());
        assertEquals(2, got.data().turn());
        assertEquals("记住我叫小鲁", ((TextBlock) got.data().message().content().get(0)).text());
        assertEquals("user", got.data().message().role());
        assertEquals(new SurfaceOp.Append(), got.surfaceIntent().surfaceOp());
    }

    @Test
    void roundTrip_assistantMessage_preservesToolCallAndUsage() {
        Message message = Message.createAssistant(
                List.of(new TextBlock("查一下"), new ToolCallBlock("call_1", "fs_read", "{\"path\":\"a.txt\"}")),
                new MessageSource.ModelMessageSource("deepseek", "v4"));
        SessionEvent original = new SessionEvent.AssistantMessage(9, TIME,
                new AssistantMessagePayload(2, 1, message, new TokenUsage(10, 20)),
                new SurfaceIntent(new SurfaceOp.Append(), null));

        SessionEvent.AssistantMessage got = assertInstanceOf(SessionEvent.AssistantMessage.class,
                SessionEventCodec.decode(SessionEventCodec.encode(original)));

        assertEquals("deepseek", ((MessageSource.ModelMessageSource) got.data().message().source()).provider());
        ToolCallBlock call = assertInstanceOf(ToolCallBlock.class, got.data().message().content().get(1));
        assertEquals("fs_read", call.name());
        assertEquals(10, got.data().usage().inputTokens());
        assertEquals(20, got.data().usage().outputTokens());
    }

    @Test
    void roundTrip_toolCallAndResult_preserveFields() {
        SessionEvent toolCall = SessionEventCodec.decode(SessionEventCodec.encode(
                new SessionEvent.ToolCall(11, TIME, new ToolCallPayload(2, 1, "call_1", "shell_execute", "{\"command\":\"pwd\"}"))));
        SessionEvent.ToolCall gotCall = assertInstanceOf(SessionEvent.ToolCall.class, toolCall);
        assertEquals("call_1", gotCall.data().callId());
        assertEquals("shell_execute", gotCall.data().name());

        SessionEvent toolResult = SessionEventCodec.decode(SessionEventCodec.encode(
                new SessionEvent.ToolResult(12, TIME,
                        new ToolResultPayload(2, 1, "call_1", "shell_execute", true, "exitCode=1", 42),
                        new SurfaceIntent(new SurfaceOp.Append(), null))));
        SessionEvent.ToolResult gotResult = assertInstanceOf(SessionEvent.ToolResult.class, toolResult);
        assertEquals(12, gotResult.seq());
        assertEquals("exitCode=1", gotResult.data().content());
        assertEquals(42, gotResult.data().durationMs());
        assertTrue(gotResult.data().error());
    }

    @Test
    void roundTrip_turnEndReason_variantsSurvive() {
        TurnEndReason[] reasons = {
                new TurnEndReason.Completed(),
                new TurnEndReason.Aborted("用户中断"),
                new TurnEndReason.Blocked(),
                new TurnEndReason.Error("模型挂了", "LLM_ERROR"),
                new TurnEndReason.MaxTokens(),
                new TurnEndReason.Interrupted()
        };
        for (TurnEndReason reason : reasons) {
            SessionEvent decoded = SessionEventCodec.decode(SessionEventCodec.encode(
                    new SessionEvent.TurnEnd(20, TIME, reason)));
            SessionEvent.TurnEnd got = assertInstanceOf(SessionEvent.TurnEnd.class, decoded);
            assertEquals(reason, got.reason(), "结束原因必须原样恢复: " + reason);
        }
    }

    @Test
    void roundTrip_chunk_stepBoundary_generic() {
        SessionEvent chunk = SessionEventCodec.decode(SessionEventCodec.encode(
                new SessionEvent.AssistantChunk(3, TIME, new AssistantChunkPayload(1, 2, "你", "text-delta"))));
        assertEquals("你", assertInstanceOf(SessionEvent.AssistantChunk.class, chunk).data().chunk());

        SessionEvent step = SessionEventCodec.decode(SessionEventCodec.encode(new SessionEvent.StepStart(4, TIME, 1, 2)));
        assertEquals(2, assertInstanceOf(SessionEvent.StepStart.class, step).step());

        SessionEvent generic = SessionEventCodec.decode(SessionEventCodec.encode(
                SessionEventFactory.compaction("摘要内容", 99)));
        SessionEvent.Generic got = assertInstanceOf(SessionEvent.Generic.class, generic);
        assertEquals(SessionEventType.SESSION_COMPACT, got.type());
        assertTrue(got.payload().contains("摘要内容"));
    }
}
