package cn.xiaofuge.deepseek.harness.domain.tool.schedule;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.schedule.IScheduleService;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.entity.ScheduleRecord;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.valobj.ScheduleView;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 调度提醒工具组：schedule_create / schedule_list / schedule_delete。
 *
 * @author luyan
 */
public final class ScheduleTools {

    private ScheduleTools() {
    }

    private abstract static class Base implements ToolDefinition {
        protected final IScheduleService schedules;
        protected final String sessionId;

        protected Base(IScheduleService schedules, String sessionId) {
            this.schedules = schedules;
            this.sessionId = sessionId;
        }

        @SuppressWarnings("unchecked")
        protected static Map<String, Object> argMap(Object args) {
            return args instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        }

        protected static String str(Map<String, Object> map, String key) {
            Object value = map.get(key);
            return value == null ? "" : String.valueOf(value).trim();
        }

        protected static long longVal(Map<String, Object> map, String key, long defaultValue) {
            Object value = map.get(key);
            if (value instanceof Number number) {
                return number.longValue();
            }
            if (value != null && !String.valueOf(value).isBlank()) {
                try {
                    return Long.parseLong(String.valueOf(value).trim());
                } catch (NumberFormatException ignored) {
                    return defaultValue;
                }
            }
            return defaultValue;
        }

        protected static String recordLine(ScheduleRecord record) {
            return "- " + record.id() + " [" + record.kind() + "] at " + record.scheduledAt()
                    + ": " + record.prompt();
        }
    }

    /** schedule_create：创建一次性或周期性提醒。 */
    public static final class Create extends Base {
        public Create(IScheduleService schedules, String sessionId) {
            super(schedules, sessionId);
        }

        @Override public String name() { return "schedule_create"; }

        @Override
        public String description() {
            return "Create a session-local reminder: set after_seconds, at (ISO-8601 instant) or every_seconds.";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false,
                    "properties", Map.of(
                            "prompt", Map.of("type", "string", "description", "提醒内容"),
                            "after_seconds", Map.of("type", "integer", "description", "多久之后触发（秒）"),
                            "at", Map.of("type", "string", "description", "目标触发时间（ISO-8601）"),
                            "every_seconds", Map.of("type", "integer", "description", "固定周期（秒）")),
                    "required", List.of("prompt"));
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            Map<String, Object> map = argMap(args);
            String prompt = str(map, "prompt");
            if (prompt.isEmpty()) {
                return ToolExecutionResult.fail("prompt is required", "MISSING_PARAM");
            }
            try {
                ScheduleRecord record;
                if (map.get("every_seconds") != null) {
                    record = schedules.createEvery(sessionId, prompt,
                            Duration.ofSeconds(longVal(map, "every_seconds", 300)));
                } else if (map.get("at") != null && !str(map, "at").isEmpty()) {
                    record = schedules.createAt(sessionId, prompt, Instant.parse(str(map, "at")));
                } else if (map.get("after_seconds") != null) {
                    record = schedules.createAfter(sessionId, prompt,
                            Duration.ofSeconds(longVal(map, "after_seconds", 60)));
                } else {
                    return ToolExecutionResult.fail(
                            "one of after_seconds / at / every_seconds is required", "MISSING_PARAM");
                }
                return ToolExecutionResult.ok("Schedule created:\n" + recordLine(record));
            } catch (RuntimeException e) {
                return ToolExecutionResult.fail("schedule_create failed: " + e.getMessage(), "EXECUTION_ERROR");
            }
        }
    }

    /** schedule_list：列出会话内提醒。 */
    public static final class ListAll extends Base {
        public ListAll(IScheduleService schedules, String sessionId) {
            super(schedules, sessionId);
        }

        @Override public String name() { return "schedule_list"; }

        @Override
        public String description() {
            return "List reminders owned by this session (in-memory; lost on restart).";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false, "properties", Map.of());
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            List<ScheduleView> views = schedules.list(sessionId);
            if (views.isEmpty()) {
                return ToolExecutionResult.ok("No active reminders.");
            }
            StringBuilder sb = new StringBuilder("Active reminders:\n");
            for (ScheduleView view : views) {
                sb.append(recordLine(view.record())).append(" [").append(view.state()).append("]\n");
            }
            return ToolExecutionResult.ok(sb.toString().trim());
        }
    }

    /** schedule_delete：删除提醒。 */
    public static final class Delete extends Base {
        public Delete(IScheduleService schedules, String sessionId) {
            super(schedules, sessionId);
        }

        @Override public String name() { return "schedule_delete"; }

        @Override
        public String description() {
            return "Delete a reminder by id (only reminders owned by this session).";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false,
                    "properties", Map.of("id", Map.of("type", "string", "description", "提醒 id")),
                    "required", List.of("id"));
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            String id = str(argMap(args), "id");
            if (id.isEmpty()) {
                return ToolExecutionResult.fail("id is required", "MISSING_PARAM");
            }
            boolean removed = schedules.delete(sessionId, id);
            if (!removed) {
                return ToolExecutionResult.fail("schedule not found: " + id, "NOT_FOUND");
            }
            return ToolExecutionResult.ok("Schedule deleted: " + id);
        }
    }
}
