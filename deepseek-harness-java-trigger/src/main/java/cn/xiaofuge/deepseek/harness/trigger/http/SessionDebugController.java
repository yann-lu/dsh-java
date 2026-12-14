package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.ISessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 第 03 站调试入口：按 sessionId 把内存事件账本读出来。
 *
 * <p>临时能力：第 07 站事件落库后改由 JDBC 查询；第 14 站控制台会有正式接口。
 * 只做只读展示，不参与业务链路。</p>
 */
@RestController
@RequestMapping("/api/debug")
public class SessionDebugController {

    private final ISessionEventStore eventStore;

    public SessionDebugController(ISessionEventStore eventStore) {
        this.eventStore = eventStore;
    }

    /** 当前内存里有哪些 session（按 map key，不是时间序）。 */
    @GetMapping("/sessions")
    public Response<List<String>> sessions() {
        return Response.success(eventStore.listHeaders());
    }

    /** 一条会话的全部事件（按 seq 升序）。 */
    @GetMapping("/sessions/{sessionId}/events")
    public Response<List<DebugEvent>> events(@PathVariable("sessionId") String sessionId) {
        List<DebugEvent> events = eventStore.readAll(sessionId).stream()
                .map(SessionDebugController::toDebugEvent)
                .toList();
        return Response.success(events);
    }

    private static DebugEvent toDebugEvent(SessionEvent event) {
        return new DebugEvent(
                event.seq(),
                event.type().name(),
                event.type().wireName(),
                event.time().toString(),
                event.isSurfaceEvent(),
                event.surfaceIntent(),
                payloadOf(event));
    }

    /** 只取事件自己的 payload，不把整个领域对象图都暴露出去。 */
    private static Object payloadOf(SessionEvent event) {
        if (event instanceof SessionEvent.UserMessage e) return e.data();
        if (event instanceof SessionEvent.AssistantChunk e) return e.data();
        if (event instanceof SessionEvent.AssistantMessage e) return e.data();
        if (event instanceof SessionEvent.ToolCall e) return e.data();
        if (event instanceof SessionEvent.ToolResult e) return e.data();
        if (event instanceof SessionEvent.TurnEnd e) return e.reason();
        if (event instanceof SessionEvent.StepStart e) return step(e.turn(), e.step());
        if (event instanceof SessionEvent.StepEnd e) return step(e.turn(), e.step());
        if (event instanceof SessionEvent.Generic e) return Map.of("payload", e.payload());
        return null;
    }

    private static Map<String, Long> step(long turn, long step) {
        Map<String, Long> body = new LinkedHashMap<>();
        body.put("turn", turn);
        body.put("step", step);
        return body;
    }

    /** 调试视图：前端表格需要的字段，JSON 友好。 */
    record DebugEvent(
            long seq,
            String type,
            String wire,
            String time,
            boolean surface,
            Object surfaceIntent,
            Object data
    ) {
    }
}
