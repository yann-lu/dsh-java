package cn.xiaofuge.deepseek.harness.domain.tool.goal;

import cn.xiaofuge.deepseek.harness.domain.goal.IGoalCommandService;
import cn.xiaofuge.deepseek.harness.domain.goal.IGoalQueryService;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalAction;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalCommandVO;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalSnapshotVO;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 目标管理工具组：goal_get / goal_create / goal_update。
 *
 * @author luyan
 */
public final class GoalTools {

    private GoalTools() {
    }

    private abstract static class Base implements ToolDefinition {
        @SuppressWarnings("unchecked")
        protected static Map<String, Object> argMap(Object args) {
            return args instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        }

        protected static String str(Map<String, Object> map, String key) {
            Object value = map.get(key);
            return value == null ? null : String.valueOf(value).trim();
        }

        protected static String snapshot(GoalSnapshotVO snapshot) {
            return snapshot == null ? "(no goal)" : String.format(
                    "sessionId=%s goalId=%s revision=%d title=%s status=%s rounds=%d/%d description=%s blockedReason=%s",
                    snapshot.sessionId(), snapshot.goalId(), snapshot.revision(), snapshot.title(),
                    snapshot.status(), snapshot.roundsStarted(), snapshot.maxRounds(),
                    snapshot.description(), snapshot.blockedReason());
        }
    }

    /** goal_get：读取当前目标。 */
    public static final class Get extends Base {
        private final IGoalQueryService query;
        private final String sessionId;

        public Get(IGoalQueryService query, String sessionId) {
            this.query = query;
            this.sessionId = sessionId;
        }

        @Override public String name() { return "goal_get"; }

        @Override
        public String description() {
            return "Get the current goal state for this session (title, status, rounds).";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false, "properties", Map.of());
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            try {
                return ToolExecutionResult.ok("Current goal:\n"
                        + query.getGoal(sessionId).map(Base::snapshot).orElse("(no active goal)"));
            } catch (RuntimeException e) {
                return ToolExecutionResult.fail("goal_get failed: " + e.getMessage(), "EXECUTION_ERROR");
            }
        }
    }

    /** goal_create：创建目标。 */
    public static final class Create extends Base {
        private final IGoalCommandService command;
        private final String sessionId;

        public Create(IGoalCommandService command, String sessionId) {
            this.command = command;
            this.sessionId = sessionId;
        }

        @Override public String name() { return "goal_create"; }

        @Override
        public String description() {
            return "Create a long-running goal for this session. Goals persist across turns and drive continuation until completed or blocked.";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false,
                    "properties", Map.of(
                            "title", Map.of("type", "string", "description", "Short goal title."),
                            "description", Map.of("type", "string", "description", "Detailed goal description."),
                            "max_rounds", Map.of("type", "integer", "description", "Optional cap on continuation rounds.")),
                    "required", List.of("title"));
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            Map<String, Object> map = argMap(args);
            String title = str(map, "title");
            if (title == null || title.isEmpty()) {
                return ToolExecutionResult.fail("title is required", "MISSING_PARAM");
            }
            Integer maxRounds = map.get("max_rounds") instanceof Number n ? n.intValue() : null;
            try {
                GoalSnapshotVO snapshot = command.apply(sessionId, new GoalCommandVO(
                        GoalAction.CREATE, null, title, str(map, "description"), null, maxRounds, null));
                return ToolExecutionResult.ok("Goal created:\n" + snapshot(snapshot));
            } catch (RuntimeException e) {
                return ToolExecutionResult.fail("goal_create failed: " + e.getMessage(), "EXECUTION_ERROR");
            }
        }
    }

    /** goal_update：更新/推进目标状态。 */
    public static final class Update extends Base {
        private final IGoalCommandService command;
        private final String sessionId;

        public Update(IGoalCommandService command, String sessionId) {
            this.command = command;
            this.sessionId = sessionId;
        }

        @Override public String name() { return "goal_update"; }

        @Override
        public String description() {
            return "Update the current goal: change title/description, or transition state (update/pause/resume/complete/block/clear).";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false,
                    "properties", Map.of(
                            "action", Map.of("type", "string",
                                    "enum", List.of("update", "pause", "resume", "complete", "block", "clear"),
                                    "description", "State transition or plain update (default update)."),
                            "title", Map.of("type", "string", "description", "New title (for update)."),
                            "description", Map.of("type", "string", "description", "New description (for update)."),
                            "blocked_reason", Map.of("type", "string", "description", "Why blocked (for block)."),
                            "continuation_enabled", Map.of("type", "boolean", "description", "Toggle auto-continuation.")));
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            Map<String, Object> map = argMap(args);
            String actionRaw = str(map, "action");
            GoalAction action;
            try {
                action = actionRaw == null || actionRaw.isEmpty()
                        ? GoalAction.UPDATE
                        : GoalAction.valueOf(actionRaw.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return ToolExecutionResult.fail("unknown goal action: " + actionRaw, "INVALID_ARGS");
            }
            Integer maxRounds = map.get("max_rounds") instanceof Number n ? n.intValue() : null;
            Boolean continuation = map.get("continuation_enabled") instanceof Boolean b ? b : null;
            try {
                GoalSnapshotVO snapshot = command.apply(sessionId, new GoalCommandVO(
                        action, null, str(map, "title"), str(map, "description"),
                        str(map, "blocked_reason"), maxRounds, continuation));
                return ToolExecutionResult.ok("Goal updated:\n" + snapshot(snapshot));
            } catch (RuntimeException e) {
                return ToolExecutionResult.fail("goal_update failed: " + e.getMessage(), "EXECUTION_ERROR");
            }
        }
    }
}
