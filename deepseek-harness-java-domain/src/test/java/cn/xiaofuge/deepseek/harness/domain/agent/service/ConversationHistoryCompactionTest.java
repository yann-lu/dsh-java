package cn.xiaofuge.deepseek.harness.domain.agent.service;

import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TurnEndReason;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 投影对压缩事件的解释：被覆盖的事件由摘要替代，摘要排在历史最前。
 */
class ConversationHistoryCompactionTest {

    private static Message user(String text) {
        return Message.createUser(List.of(new TextBlock(text)), new MessageSource.UserResources());
    }

    private static Message assistant(String text) {
        return Message.createAssistant(List.of(new TextBlock(text)),
                new MessageSource.ModelMessageSource("p", "m"));
    }

    @Test
    void compaction_replacesCoveredEventsWithSummaryMessage() {
        SessionLog session = new SessionLog("s-compact");
        // 第一轮
        session.append(SessionEventFactory.userMessage(1, 1, user("第一句")));
        session.append(SessionEventFactory.assistantMessage(1, 1, assistant("第一答"), null));
        long firstAnswerSeq = 2;
        session.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));
        // 第二轮
        session.append(SessionEventFactory.userMessage(2, 1, user("第二句")));
        session.append(SessionEventFactory.assistantMessage(2, 1, assistant("第二答"), null));
        session.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));

        ConversationHistory history = new ConversationHistory();
        assertEquals(4, history.rebuildCompletedTurns(session).size());

        // 把第一轮压成摘要
        session.append(SessionEventFactory.compaction("用户先说了第一句，我回了一答", firstAnswerSeq));

        List<Message> rebuilt = history.rebuildCompletedTurns(session);
        assertEquals(3, rebuilt.size(), "两条旧消息被一条摘要替代");
        assertTrue(textOf(rebuilt.get(0)).contains("此前对话摘要"), "摘要排在历史最前");
        assertEquals("第二句", textOf(rebuilt.get(1)));
        assertEquals("第二答", textOf(rebuilt.get(2)));
    }

    @Test
    void latestCompactionWins_overEarlierOnes() {
        SessionLog session = new SessionLog("s-compact-2");
        session.append(SessionEventFactory.userMessage(1, 1, user("A")));
        session.append(SessionEventFactory.assistantMessage(1, 1, assistant("a"), null));
        session.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));
        session.append(SessionEventFactory.userMessage(2, 1, user("B")));
        session.append(SessionEventFactory.assistantMessage(2, 1, assistant("b"), null));
        session.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));

        session.append(SessionEventFactory.compaction("第一次摘要 A+a", 2));
        session.append(SessionEventFactory.userMessage(3, 1, user("C")));
        session.append(SessionEventFactory.assistantMessage(3, 1, assistant("c"), null));
        session.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));
        session.append(SessionEventFactory.compaction("第二次摘要 A+a+B+b", 6));

        List<Message> rebuilt = new ConversationHistory().rebuildCompletedTurns(session);
        // 第二次摘要覆盖到 seq6，之后只剩第三轮的 C/c
        assertEquals(3, rebuilt.size());
        assertTrue(textOf(rebuilt.get(0)).contains("第二次摘要"), "以最近一次摘要为准");
        assertEquals("C", textOf(rebuilt.get(1)));
    }

    @Test
    void brokenCompactionPayload_isIgnored() {
        SessionLog session = new SessionLog("s-compact-broken");
        session.append(SessionEventFactory.userMessage(1, 1, user("你好")));
        session.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));
        session.append(SessionEventFactory.generic(
                cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType.SESSION_COMPACT,
                "not-json"));

        List<Message> rebuilt = new ConversationHistory().rebuildCompletedTurns(session);
        assertEquals(1, rebuilt.size(), "坏摘要不能让整段历史消失");
        assertEquals("你好", textOf(rebuilt.get(0)));
    }

    private static String textOf(Message message) {
        StringBuilder text = new StringBuilder();
        for (var block : message.content()) {
            if (block instanceof TextBlock t) {
                text.append(t.text());
            }
        }
        return text.toString();
    }
}
