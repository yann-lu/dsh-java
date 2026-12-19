package cn.xiaofuge.deepseek.harness.domain.todo.service;

import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TodoItemPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory;
import cn.xiaofuge.deepseek.harness.domain.todo.model.valobj.TodoItem;
import cn.xiaofuge.deepseek.harness.domain.todo.model.valobj.TodoWriteResultVO;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 待办写入领域服务：校验完整待办列表 → 写 todo/write 事件 → 返回统计。
 *
 * @author luyan
 */
public class TodoWriteService {

    public TodoWriteResultVO write(SessionLog session, List<TodoItem> todos, boolean allowParallelInProgress) {
        if (session == null) {
            throw new IllegalArgumentException("session must not be null");
        }
        if (todos == null) {
            throw new IllegalArgumentException("todos must not be null");
        }
        Set<String> seen = new HashSet<>();
        int active = 0;
        List<TodoItem> normalized = new ArrayList<>();
        for (TodoItem todo : todos) {
            if (todo == null) {
                throw new IllegalArgumentException("todo item must not be null");
            }
            String content = todo.content().trim();
            if (!seen.add(content)) {
                throw new IllegalArgumentException("duplicate todo content: " + content);
            }
            if (todo.status() == TodoItem.Status.IN_PROGRESS) {
                active++;
            }
            normalized.add(new TodoItem(content, todo.status()));
        }
        if (!allowParallelInProgress && active > 1) {
            throw new IllegalArgumentException("at most one task may be in_progress");
        }
        List<TodoItemPayload> payloads = normalized.stream()
                .map(item -> new TodoItemPayload(item.content(), item.status().wire()))
                .toList();
        session.append(SessionEventFactory.todoWrite(payloads));

        int pending = (int) normalized.stream().filter(i -> i.status() == TodoItem.Status.PENDING).count();
        int inProgress = (int) normalized.stream().filter(i -> i.status() == TodoItem.Status.IN_PROGRESS).count();
        int completed = (int) normalized.stream().filter(i -> i.status() == TodoItem.Status.COMPLETED).count();
        return new TodoWriteResultVO(normalized, pending, inProgress, completed);
    }

    public List<TodoItem> foldTodos(SessionLog session) {
        if (session == null) {
            throw new IllegalArgumentException("session must not be null");
        }
        List<TodoItem> result = new ArrayList<>();
        for (SessionEvent event : session.events()) {
            if (event instanceof SessionEvent.TodoWrite write) {
                result = write.data().todos().stream()
                        .map(item -> new TodoItem(item.content(), TodoItem.Status.fromWire(item.status())))
                        .toList();
            }
        }
        return List.copyOf(result);
    }
}
