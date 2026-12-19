package cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj;

import java.util.Optional;

/**
 * 工作流运行结果。
 *
 * @author luyan
 */
public record WorkflowResult(
        Object value,
        WorkflowStopReason stopReason,
        Optional<String> error,
        int agentCount
) {
    public WorkflowResult {
        error = error == null ? Optional.empty() : error;
    }

    public static WorkflowResult completed(Object value, int agentCount) {
        return new WorkflowResult(value, WorkflowStopReason.COMPLETED, Optional.empty(), agentCount);
    }

    public static WorkflowResult cancelled(int agentCount) {
        return new WorkflowResult(null, WorkflowStopReason.CANCELLED, Optional.of("cancelled"), agentCount);
    }

    public static WorkflowResult error(String error, int agentCount) {
        return new WorkflowResult(null, WorkflowStopReason.ERROR, Optional.ofNullable(error), agentCount);
    }
}
