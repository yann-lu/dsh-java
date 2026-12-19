package cn.xiaofuge.deepseek.harness.domain.todo.service;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.todo.model.valobj.TodoItem;
import cn.xiaofuge.deepseek.harness.domain.todo.model.valobj.TodoWriteResultVO;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * todo_write 工具：接收完整待办列表并写入会话事件。
 *
 * @author luyan
 */
public class TodoWriteTool implements ToolDefinition {

    private final SessionLog session;
    private final boolean allowParallelInProgress;
    private final TodoWriteService todoWriteService;

    public TodoWriteTool(SessionLog session, boolean allowParallelInProgress, TodoWriteService todoWriteService) {
        this.session = session;
        this.allowParallelInProgress = allowParallelInProgress;
        this.todoWriteService = todoWriteService;
    }

    @Override
    public String name() {
        return "todo_write";
    }

    @Override
    public String description() {
        return "Record and update a structured task list for the current work. Send the ENTIRE list every call — it REPLACES the previous list. "
                + "Keep AT MOST ONE todo in_progress at a time; statuses: pending | in_progress | completed.";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of(
                        "todos", Map.of("type", "array",
                                "description", "The COMPLETE task list, replacing any previous list.",
                                "items", Map.of("type", "object", "additionalProperties", false,
                                        "properties", Map.of(
                                                "content", Map.of("type", "string", "description", "Short imperative task line."),
                                                "status", Map.of("type", "string",
                                                        "enum", List.of("pending", "in_progress", "completed"))),
                                        "required", List.of("content", "status")))),
                "required", List.of("todos"));
    }

    @Override
    @SuppressWarnings("unchecked")
    public ToolExecutionResult execute(Map<String, Object> args) {
        try {
            Map<String, Object> argMap = args == null ? Map.of() : args;
            Object rawValue = argMap.get("todos");
            if (!(rawValue instanceof List<?> rawList)) {
                return ToolExecutionResult.fail("todos parameter is required", "MISSING_PARAM");
            }
            List<TodoItem> todos = new ArrayList<>();
            for (Object raw : rawList) {
                if (!(raw instanceof Map<?, ?> rawMap)) {
                    return ToolExecutionResult.fail("invalid todo item", "INVALID_TODO");
                }
                Object contentValue = rawMap.get("content");
                String content = contentValue == null ? null : String.valueOf(contentValue).trim();
                Object statusValue = rawMap.get("status");
                if (content == null || content.isEmpty() || statusValue == null) {
                    return ToolExecutionResult.fail("invalid todo: content and status are required", "INVALID_TODO");
                }
                todos.add(new TodoItem(content, TodoItem.Status.fromWire(String.valueOf(statusValue))));
            }
            TodoWriteResultVO result = todoWriteService.write(session, todos, allowParallelInProgress);
            return ToolExecutionResult.ok(String.format(
                    "Updated todo list: %d pending, %d in progress, %d completed.",
                    result.pending(), result.inProgress(), result.completed()));
        } catch (RuntimeException e) {
            return ToolExecutionResult.fail("todo_write failed: " + e.getMessage(), "EXECUTION_ERROR");
        }
    }
}
