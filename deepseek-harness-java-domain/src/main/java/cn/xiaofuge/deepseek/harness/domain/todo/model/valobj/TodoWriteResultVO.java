package cn.xiaofuge.deepseek.harness.domain.todo.model.valobj;

import java.util.List;

/**
 * 待办写入结果。
 *
 * @author luyan
 */
public record TodoWriteResultVO(
        List<TodoItem> todos,
        int pending,
        int inProgress,
        int completed
) {
    public TodoWriteResultVO {
        todos = todos == null ? List.of() : List.copyOf(todos);
    }
}
