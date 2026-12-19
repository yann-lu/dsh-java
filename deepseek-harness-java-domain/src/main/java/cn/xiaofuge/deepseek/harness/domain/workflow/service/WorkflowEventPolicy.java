package cn.xiaofuge.deepseek.harness.domain.workflow.service;

import cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj.WorkflowResult;

/**
 * 工作流运行事件策略：把运行结果映射成对外事件的领域语义。
 *
 * @author luyan
 */
public record WorkflowEventPolicy(
        String runId,
        Kind kind,
        String status,
        String output,
        String error
) {
    public enum Kind {
        DONE,
        ERROR
    }

    public static WorkflowEventPolicy completed(String runId, WorkflowResult result, Throwable error) {
        if (error != null) {
            return new WorkflowEventPolicy(runId, Kind.ERROR, "ERROR", "",
                    error.getMessage() != null ? error.getMessage() : error.getClass().getSimpleName());
        }
        WorkflowResult safe = result == null ? WorkflowResult.error("empty result", 0) : result;
        return new WorkflowEventPolicy(
                runId,
                Kind.DONE,
                safe.stopReason() == null ? "COMPLETED" : safe.stopReason().name(),
                safe.value() == null ? "" : safe.value().toString(),
                safe.error().orElse(null));
    }
}
