package cn.xiaofuge.deepseek.harness.domain.task.service;

import cn.xiaofuge.deepseek.harness.domain.task.adapter.repository.ITaskRepository;
import cn.xiaofuge.deepseek.harness.domain.task.model.entity.HarnessTask;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.HarnessStatus;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.TaskExecutionResult;

import java.util.List;

/**
 * 提交期审批：把 PENDING_APPROVAL 的任务放行，并驱动它进入执行。
 *
 * <p><b>和运行期审批（第 06 站）是两道不同的门</b>：</p>
 * <ul>
 *   <li><b>提交期审批</b>（本类）：任务要用的工具里有没有需审批的？有 → 停下等人批准整件事；</li>
 *   <li><b>运行期审批</b>（{@code RuntimeApprovalGate}）：执行过程中模型真的要调某个工具时，再问一次。</li>
 * </ul>
 *
 * <p>两者都要保留：前者挡住「根本不让你开始」，后者挡住「开始了但这一步要单独确认」。</p>
 *
 * @author luyan
 */
public class TaskApprovalService {

    private final ITaskRepository repository;
    private final HarnessExecutionService executionService;

    public TaskApprovalService(ITaskRepository repository, HarnessExecutionService executionService) {
        this.repository = repository;
        this.executionService = executionService;
    }

    /**
     * 审批通过并执行。
     *
     * <p>幂等：重复审批不会重复执行——状态已离开 PENDING_APPROVAL 后，直接返回当前状态。
     * 并发审批靠 CAS（PENDING_APPROVAL → QUEUED）保证只有一个人真正推进。</p>
     */
    public TaskExecutionResult approve(String sessionId) {
        HarnessTask task = repository.findBySessionId(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("任务不存在: " + sessionId));

        if (task.status() == HarnessStatus.PENDING_APPROVAL) {
            boolean moved = repository.transition(sessionId,
                    HarnessStatus.PENDING_APPROVAL, HarnessStatus.QUEUED);
            if (!moved) {
                // 另一个线程刚好批完了：重读一次，返回它推进到的状态
                HarnessTask latest = repository.findBySessionId(sessionId)
                        .orElseThrow(() -> new IllegalArgumentException("任务不存在: " + sessionId));
                return new TaskExecutionResult(sessionId, latest.status(), null, null);
            }
            return executionService.executeSession(sessionId);
        }

        return switch (task.status()) {
            // 已经批过且执行完了（或正在执行）：重复审批给出当前状态，不重跑
            case QUEUED, RUNNING, COMPLETED -> new TaskExecutionResult(sessionId, task.status(), null, null);
            case FAILED -> throw new IllegalStateException("任务已失败，不能再审批执行: " + sessionId);
            case CREATED -> throw new IllegalStateException("任务尚未入队: " + sessionId);
            // 上面的 if 已经处理了 PENDING_APPROVAL，这里只为 switch 穷尽
            case PENDING_APPROVAL -> throw new IllegalStateException("任务待审批: " + sessionId);
        };
    }

    /** 待审批任务列表（给审批人看的待办）。 */
    public List<HarnessTask> listPendingApprovals(int limit) {
        return repository.findByStatus(HarnessStatus.PENDING_APPROVAL, limit);
    }
}
