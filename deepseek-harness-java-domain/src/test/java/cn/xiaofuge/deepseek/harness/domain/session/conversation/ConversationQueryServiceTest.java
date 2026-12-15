package cn.xiaofuge.deepseek.harness.domain.session.conversation;

import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.InMemorySessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionHeader;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TurnEndReason;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 控制台查询：会话列表、消息、事件、增量读。
 */
class ConversationQueryServiceTest {

    private static Message user(String text) {
        return Message.createUser(List.of(new TextBlock(text)), new MessageSource.UserResources());
    }

    private static Message assistant(String text) {
        return Message.createAssistant(List.of(new TextBlock(text)),
                new MessageSource.ModelMessageSource("p", "m"));
    }

    @Test
    void listsSessionsWithAgentAndCounts() {
        InMemorySessionEventStore store = new InMemorySessionEventStore();
        store.saveHeader(new SessionHeader("s-1", "agent-x", "/tmp", Instant.parse("2026-12-14T10:00:00Z")));
        SessionLog log = new SessionLog("s-1");
        log.append(SessionEventFactory.userMessage(1, 1, user("问题")));
        log.append(SessionEventFactory.assistantMessage(1, 1, assistant("回答"), null));
        log.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));
        store.appendBatch("s-1", log.events());

        List<ConversationQueryService.SessionSummary> sessions =
                new ConversationQueryService(store).listSessions(10);

        assertEquals(1, sessions.size());
        assertEquals("agent-x", sessions.get(0).agentId());
        assertEquals(2, sessions.get(0).messageCount());
        assertEquals(3, sessions.get(0).lastSeq());
    }

    @Test
    void messages_includeToolAndSummaryLines() {
        InMemorySessionEventStore store = new InMemorySessionEventStore();
        SessionLog log = new SessionLog("s-2");
        log.append(SessionEventFactory.userMessage(1, 1, user("跑个命令")));
        Message withCall = Message.createAssistant(
                List.of(new cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolCallBlock("c1", "shell_execute", "{}")),
                new MessageSource.ModelMessageSource("p", "m"));
        log.append(SessionEventFactory.assistantMessage(1, 1, withCall, null));
        log.append(SessionEventFactory.toolCall(1, 1, "c1", "shell_execute", "{\"command\":\"pwd\"}"));
        log.append(SessionEventFactory.toolResult(1, 1, "c1", "shell_execute", false, "/tmp", 5));
        log.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));
        log.append(SessionEventFactory.compaction("之前跑过 pwd", 4));
        store.appendBatch("s-2", log.events());

        List<Map<String, Object>> messages = new ConversationQueryService(store).messages("s-2");

        assertEquals("user", messages.get(0).get("role"));
        assertEquals("assistant", messages.get(1).get("role"));
        assertTrue(messages.get(1).containsKey("toolCalls"));
        assertEquals("tool", messages.get(2).get("role"));
        assertEquals("shell_execute", messages.get(2).get("toolName"));
        Map<String, Object> summary = messages.get(3);
        assertEquals("summary", summary.get("role"));
        assertEquals("之前跑过 pwd", summary.get("content"));
    }

    @Test
    void events_supportIncrementalRead() {
        InMemorySessionEventStore store = new InMemorySessionEventStore();
        SessionLog log = new SessionLog("s-3");
        log.append(SessionEventFactory.userMessage(1, 1, user("一")));
        log.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));
        log.append(SessionEventFactory.userMessage(2, 1, user("二")));
        store.appendBatch("s-3", log.events());

        ConversationQueryService service = new ConversationQueryService(store);
        assertEquals(3, service.events("s-3", 0).size());
        assertEquals(1, service.events("s-3", 2).size());
        assertEquals("user/message", service.events("s-3", 2).get(0).type());
    }
}
