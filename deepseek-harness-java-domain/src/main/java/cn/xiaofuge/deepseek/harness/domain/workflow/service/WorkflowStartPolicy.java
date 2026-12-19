package cn.xiaofuge.deepseek.harness.domain.workflow.service;

import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowStartRequest;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj.WorkflowMeta;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 工作流启动策略：把临时提示词装配成标准启动请求。
 *
 * @author luyan
 */
public final class WorkflowStartPolicy {

    public static final String ADHOC_WORKFLOW_NAME = "adhoc-workflow";

    private WorkflowStartPolicy() {
    }

    public static WorkflowStartRequest adhoc(String prompt, String cwd, Map<String, Object> args) {
        return WorkflowStartRequest.prompt(
                prompt, ADHOC_WORKFLOW_NAME, cwd, args);
    }

    public static WorkflowMeta adhocMeta() {
        return new WorkflowMeta(ADHOC_WORKFLOW_NAME, "Ad-hoc prompt workflow",
                Optional.of("一次性提示词工作流"), List.of());
    }
}
