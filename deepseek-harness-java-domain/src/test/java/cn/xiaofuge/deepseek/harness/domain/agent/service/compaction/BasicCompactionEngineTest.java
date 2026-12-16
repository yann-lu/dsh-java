package cn.xiaofuge.deepseek.harness.domain.agent.service.compaction;

import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 压缩引擎：什么时候压、压哪一段、边界 seq 怎么算。
 */
class BasicCompactionEngineTest {

    private static Message user(String text) {
        return Message.createUser(List.of(new TextBlock(text)), new MessageSource.UserResources());
    }

    private static Message assistant(String text) {
        return Message.createAssistant(List.of(new TextBlock(text)),
                new MessageSource.ModelMessageSource("p", "m"));
    }

    @Test
    void shouldCompact_needsBothThresholdAndMinMessages() {
        BasicCompactionEngine engine = new BasicCompactionEngine(10, 4);

        List<Message> two = List.of(user("很长很长的消息内容"), assistant("也很长很长的回答内容"));
        assertFalse(engine.shouldCompact(two), "消息条数不足不压：压完只剩一两条没意义");

        List<Message> four = List.of(two.get(0), two.get(1), two.get(0), two.get(1));
        assertTrue(engine.shouldCompact(four));

        BasicCompactionEngine huge = new BasicCompactionEngine(100_000, 4);
        assertFalse(huge.shouldCompact(four), "没到阈值不压");
    }

    @Test
    void keepCount_keepsLastQuarterAtLeastOne() {
        BasicCompactionEngine engine = new BasicCompactionEngine(100, 2);
        assertEquals(1, engine.keepCount(4));
        assertEquals(2, engine.keepCount(8));
        assertEquals(1, engine.keepCount(1));
    }

    @Test
    void oldMessages_isPrefix_andTranscriptIncludesRoles() {
        BasicCompactionEngine engine = new BasicCompactionEngine(100, 2);
        List<Message> history = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            history.add(i % 2 == 0 ? user("问题" + i) : assistant("回答" + i));
        }

        List<Message> old = engine.oldMessages(history);
        assertEquals(6, old.size(), "保留最近 2 条，前 6 条被压");
        assertEquals("问题0", ((TextBlock) old.get(0).content().get(0)).text());

        String transcript = engine.transcript(old);
        assertTrue(transcript.contains("user: 问题0"));
        assertTrue(transcript.contains("assistant: 回答1"));
    }

    @Test
    void coversThroughSeq_mapsOldMessageCountBackToEventSeq() {
        SessionLog session = new SessionLog("s-cover");
        // 造两轮：每轮 user + step + assistant + step + turnEnd
        for (int turn = 1; turn <= 3; turn++) {
            session.append(SessionEventFactory.userMessage(turn, 1, user("问题" + turn)));
            session.append(SessionEventFactory.stepStart(turn, 1));
            session.append(SessionEventFactory.assistantMessage(turn, 1, assistant("回答" + turn), null));
            session.append(SessionEventFactory.stepEnd(turn, 1));
            session.append(SessionEventFactory.turnEnd(new cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TurnEndReason.Completed()));
        }
        BasicCompactionEngine engine = new BasicCompactionEngine(1, 2);
        cn.xiaofuge.deepseek.harness.domain.agent.service.ConversationHistory history =
                new cn.xiaofuge.deepseek.harness.domain.agent.service.ConversationHistory();

        // 投影消息顺序：user1(seq1), answer1(seq3), user2(seq6), answer2(seq8), user3(seq11), answer3(seq13)
        long covers = engine.coversThroughSeq(history.projectedSeqs(session), 4);
        assertEquals(8, covers, "第 4 条消息（第二轮回答）对应的事件 seq");

        // 如果已经有过一次压缩（覆盖到 seq8），下一次的投影里摘要消息占第 1 个位置
        session.append(SessionEventFactory.compaction("旧摘要", covers));
        long second = engine.coversThroughSeq(history.projectedSeqs(session), 2);
        assertEquals(11, second, "摘要算第 1 条，第二条是第三轮 user（seq11）");
    }
}
