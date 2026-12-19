package cn.xiaofuge.deepseek.harness.domain.workflow;

import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowRun;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowStartRequest;

/**
 * 工作流服务接口。
 *
 * @author luyan
 */
public interface IWorkflowService {

    WorkflowRun start(WorkflowStartRequest request);

    void cancel(String runId, String reason);
}
