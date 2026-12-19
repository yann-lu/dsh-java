package cn.xiaofuge.deepseek.harness.domain.workflow.model.entity;

import cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj.WorkflowMeta;

import java.util.Map;
import java.util.Optional;

/**
 * 工作流启动请求（当前本地实现把 script 当作提示词执行）。
 *
 * @author luyan
 */
public record WorkflowStartRequest(
        String script,
        WorkflowMeta meta,
        Optional<Object> args,
        Optional<String> subagentProvider,
        Optional<Integer> maxTotalAgents,
        String parentSessionId,
        String parentCwd
) {
    public WorkflowStartRequest {
        args = args == null ? Optional.empty() : args;
        subagentProvider = subagentProvider == null ? Optional.empty() : subagentProvider;
        maxTotalAgents = maxTotalAgents == null ? Optional.empty() : maxTotalAgents;
    }

    public static WorkflowStartRequest prompt(String prompt, String name, String cwd, Map<String, Object> args) {
        WorkflowMeta meta = new WorkflowMeta(
                name == null || name.isBlank() ? "adhoc-workflow" : name,
                "Ad-hoc prompt workflow",
                Optional.of("一次性的提示词工作流"),
                java.util.List.of());
        return new WorkflowStartRequest(prompt, meta, Optional.ofNullable(args), Optional.empty(),
                Optional.empty(), null, cwd);
    }
}
