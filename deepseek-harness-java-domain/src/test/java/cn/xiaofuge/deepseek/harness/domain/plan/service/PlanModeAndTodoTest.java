package cn.xiaofuge.deepseek.harness.domain.plan.service;

import cn.xiaofuge.deepseek.harness.domain.plan.model.valobj.PlanModeState;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventCodec;
import cn.xiaofuge.deepseek.harness.domain.todo.model.valobj.TodoItem;
import cn.xiaofuge.deepseek.harness.domain.todo.model.valobj.TodoWriteResultVO;
import cn.xiaofuge.deepseek.harness.domain.todo.service.TodoWriteService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlanModeAndTodoTest {

    @Test
    void planModeStateFoldsFromSessionEventsAndInjectsPrompt() {
        SessionLog session = new SessionLog("s-plan");
        PlanModeService service = new PlanModeService();

        assertInstanceOf(PlanModeState.Off.class, service.foldState(session));
        assertTrue(service.promptInstruction(session) == null);

        service.enterPlanMode(session);
        assertInstanceOf(PlanModeState.Planning.class, service.foldState(session));
        assertNotNull(service.promptInstruction(session));
        SessionEvent enterEvent = session.events().get(0);
        assertEquals(SessionEventType.PLAN_MODE_CHANGE, enterEvent.type());

        service.submitPlan(session, "1. 读代码\n2. 改代码\n3. 验证");
        PlanModeState state = service.foldState(session);
        assertInstanceOf(PlanModeState.Approved.class, state);
        assertEquals("1. 读代码\n2. 改代码\n3. 验证", ((PlanModeState.Approved) state).plan());
        assertTrue(service.promptInstruction(session) == null);
    }

    @Test
    void todoWriteValidatesListAndFoldsLatestEvent() {
        TodoWriteService service = new TodoWriteService();
        SessionLog session = new SessionLog("s-todo");

        TodoWriteResultVO result = service.write(session, List.of(
                new TodoItem("写设计", TodoItem.Status.COMPLETED),
                new TodoItem("写代码", TodoItem.Status.IN_PROGRESS),
                new TodoItem("写测试", TodoItem.Status.PENDING)), false);
        assertEquals(1, result.pending());
        assertEquals(1, result.inProgress());
        assertEquals(1, result.completed());
        assertEquals(SessionEventType.TODO_WRITE, session.events().get(0).type());
        assertEquals(3, service.foldTodos(session).size());

        service.write(session, List.of(
                new TodoItem("剩最后一步", TodoItem.Status.IN_PROGRESS)), false);
        assertEquals(1, service.foldTodos(session).size());
        assertEquals("剩最后一步", service.foldTodos(session).get(0).content());

        assertThrows(IllegalArgumentException.class, () -> service.write(session, List.of(
                new TodoItem("a", TodoItem.Status.IN_PROGRESS),
                new TodoItem("b", TodoItem.Status.IN_PROGRESS)), false));
        assertThrows(IllegalArgumentException.class, () -> service.write(session, List.of(
                new TodoItem("dup", TodoItem.Status.PENDING),
                new TodoItem("dup", TodoItem.Status.COMPLETED)), false));
    }

    @Test
    void newEventTypesSurviveCodecRoundTrip() {
        SessionLog session = new SessionLog("s-codec");
        session.append(cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory.planModeEnter());
        session.append(cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory.todoWrite(
                List.of(new cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TodoItemPayload(
                        "任务一", "pending"))));

        for (SessionEvent event : session.events()) {
            String json = SessionEventCodec.encode(event);
            SessionEvent decoded = SessionEventCodec.decode(json);
            assertEquals(event.type(), decoded.type());
            assertEquals(event.seq(), decoded.seq());
        }
        SessionEvent todo = SessionEventCodec.decode(SessionEventCodec.encode(session.events().get(1)));
        assertInstanceOf(SessionEvent.TodoWrite.class, todo);
        assertEquals("任务一", ((SessionEvent.TodoWrite) todo).data().todos().get(0).content());
    }
}
