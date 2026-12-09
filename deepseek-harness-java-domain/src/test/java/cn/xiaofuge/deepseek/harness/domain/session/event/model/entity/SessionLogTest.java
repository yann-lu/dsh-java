package cn.xiaofuge.deepseek.harness.domain.session.event.model.entity;

import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TurnEndReason;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link SessionLog} 单元测试：seq 分配、批量追加、快照隔离与恢复续号。
 */
class SessionLogTest {

    @Test
    void append_assignsMonotonicSeqFromOne() {
        SessionLog log = new SessionLog("s-1");

        SessionEvent first = log.append(SessionEventFactory.turnStart());
        SessionEvent second = log.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));

        assertEquals(1L, first.seq());
        assertEquals(2L, second.seq());
        assertEquals(2, log.size());
        assertEquals(2L, log.lastSeq());
    }

    @Test
    void appendBatch_assignsContinuousSeqsInInputOrder() {
        SessionLog log = new SessionLog("s-2");

        List<SessionEvent> appended = log.appendBatch(List.of(
                SessionEventFactory.turnStart(),
                SessionEventFactory.stepStart(1, 1),
                SessionEventFactory.stepEnd(1, 1)));

        assertEquals(List.of(1L, 2L, 3L), appended.stream().map(SessionEvent::seq).toList());
        assertEquals(3L, log.lastSeq());
    }

    @Test
    void events_returnsImmutableSnapshot() {
        SessionLog log = new SessionLog("s-3");
        log.append(SessionEventFactory.turnStart());

        List<SessionEvent> snapshot = log.events();

        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.add(SessionEventFactory.turnStart()),
                "外部拿到的是副本，不能反向污染日志");
        assertEquals(1, log.size());
    }

    @Test
    void restore_rebuildsLogAndContinuesFromLastSeq() {
        SessionLog original = new SessionLog("s-4");
        original.append(SessionEventFactory.turnStart());
        original.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));

        SessionLog restored = new SessionLog("s-4");
        restored.restore(original.events());

        assertEquals(2, restored.size());
        assertEquals(2L, restored.lastSeq());
        assertEquals(3L, restored.append(SessionEventFactory.turnStart()).seq());
    }

    @Test
    void append_preservesVariantPayloadWhenAssigningSeq() {
        SessionLog log = new SessionLog("s-5");

        SessionEvent event = log.append(SessionEventFactory.turnEnd(
                new TurnEndReason.Error("模型返回空内容", "EMPTY_RESPONSE")));

        SessionEvent.TurnEnd turnEnd = (SessionEvent.TurnEnd) event;
        TurnEndReason.Error reason = (TurnEndReason.Error) turnEnd.reason();
        assertEquals("模型返回空内容", reason.message());
        assertEquals("EMPTY_RESPONSE", reason.code());
        assertEquals(1L, event.seq());
    }
}
