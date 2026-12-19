package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.ISessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 待办投影查询（第 12 站）：从会话事件里折叠最新的 todo/write 事件。
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/todos")
public class TodoQueryController {

    private final ISessionEventStore eventStore;

    public TodoQueryController(ISessionEventStore eventStore) {
        this.eventStore = eventStore;
    }

    @GetMapping("/{sessionId}")
    public Response<List<Map<String, String>>> todos(@PathVariable("sessionId") String sessionId) {
        try {
            List<Map<String, String>> todos = new ArrayList<>();
            for (SessionEvent event : eventStore.readAll(sessionId)) {
                if (event instanceof SessionEvent.TodoWrite write) {
                    todos = write.data().todos().stream()
                            .map(item -> Map.of("content", item.content(), "status", item.status()))
                            .toList();
                }
            }
            return Response.success(todos);
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }
}
