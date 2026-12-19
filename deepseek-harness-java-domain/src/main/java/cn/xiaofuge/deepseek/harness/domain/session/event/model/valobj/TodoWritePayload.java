package cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj;

import java.util.List;

/**
 * 待办写入事件载荷（每次写入都是完整列表，覆盖之前的待办）。
 *
 * @author luyan
 */
public record TodoWritePayload(List<TodoItemPayload> todos) {
    public TodoWritePayload {
        todos = todos == null ? List.of() : List.copyOf(todos);
    }
}
