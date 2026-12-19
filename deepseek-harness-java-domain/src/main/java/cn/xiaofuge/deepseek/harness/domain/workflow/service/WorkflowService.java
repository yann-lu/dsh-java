package cn.xiaofuge.deepseek.harness.domain.workflow.service;

import cn.xiaofuge.deepseek.harness.domain.workflow.IWorkflowService;
import cn.xiaofuge.deepseek.harness.domain.workflow.adapter.port.IWorkflowEnginePort;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowRun;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowStartRequest;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 工作流服务：登记运行句柄、结果完成后清理内存状态、按 runId 取消。
 *
 * @author luyan
 */
public class WorkflowService implements IWorkflowService {

    private final IWorkflowEnginePort enginePort;
    private final ConcurrentHashMap<String, WorkflowRun> liveRuns = new ConcurrentHashMap<>();

    public WorkflowService(IWorkflowEnginePort enginePort) {
        this.enginePort = enginePort;
    }

    @Override
    public WorkflowRun start(WorkflowStartRequest request) {
        WorkflowRun run = enginePort.start(request);
        liveRuns.put(run.id(), run);
        run.result().whenComplete((result, error) -> liveRuns.remove(run.id()));
        return run;
    }

    @Override
    public void cancel(String runId, String reason) {
        WorkflowRun run = liveRuns.get(runId);
        if (run != null) {
            run.cancel(reason);
        }
    }
}
