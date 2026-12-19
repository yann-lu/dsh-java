package cn.xiaofuge.deepseek.harness.domain.plan;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.plan.service.PlanModeService;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;

import java.util.List;
import java.util.Map;

/**
 * exit_plan_mode 工具：提交计划文本，退出计划模式（记录 plan/mode 事件）。
 *
 * @author luyan
 */
public class ExitPlanModeTool implements ToolDefinition {

    private final SessionLog session;
    private final PlanModeService planModeService;

    public ExitPlanModeTool(SessionLog session, PlanModeService planModeService) {
        this.session = session;
        this.planModeService = planModeService;
    }

    @Override
    public String name() {
        return "exit_plan_mode";
    }

    @Override
    public String description() {
        return "Submit your proposed plan to the user for approval. This exits plan mode.";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of(
                        "plan", Map.of("type", "string",
                                "description", "The proposed plan to present to the user for approval.")),
                "required", List.of("plan"));
    }

    @Override
    public ToolExecutionResult execute(Map<String, Object> args) {
        Object planValue = args == null ? null : args.get("plan");
        String plan = planValue == null ? null : String.valueOf(planValue);
        if (plan == null || plan.isBlank()) {
            return ToolExecutionResult.fail("plan parameter is required and must be non-empty", "MISSING_PARAM");
        }
        try {
            planModeService.submitPlan(session, plan);
            return ToolExecutionResult.ok("Plan submitted for approval.");
        } catch (RuntimeException e) {
            return ToolExecutionResult.fail("exit_plan_mode failed: " + e.getMessage(), "EXECUTION_ERROR");
        }
    }
}
