package cn.xiaofuge.deepseek.harness.domain.workflow.adapter.port;

import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowRun;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowStartRequest;

/**
 * 工作流引擎端口。
 *
 * @author luyan
 */
public interface IWorkflowEnginePort {

    WorkflowRun start(WorkflowStartRequest request);
}
