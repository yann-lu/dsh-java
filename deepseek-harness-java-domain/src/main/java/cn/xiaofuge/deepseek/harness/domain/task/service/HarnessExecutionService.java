package cn.xiaofuge.deepseek.harness.domain.task.service;

import cn.xiaofuge.deepseek.harness.domain.task.adapter.repository.ITaskRepository;
import cn.xiaofuge.deepseek.harness.domain.task.execution.adapter.port.ITaskExecutionPort;
import cn.xiaofuge.deepseek.harness.domain.task.execution.adapter.port.ITaskExecutionPort.TaskExecutionOutcome;
import cn.xiaofuge.deepseek.harness.domain.task.model.entity.HarnessTask;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.HarnessStatus;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.TaskExecutionResult;

/**
 * 执行服务：把一条 QUEUED 的任务推进到 COMPLETED / FAILED。
 *
 * <p>四条纪律，整站的核心都在这：</p>
 * <ol>
 *   <li><b>不在事务里跑模型</b>：这里没有 {@code @Transactional}。状态迁移各自是一句小事务
 *       （CAS 一句 SQL），模型调用发生在两句迁移之间、事务之外。否则几分钟的 LLM 调用
 *       会把数据库连接占死。</li>
 *   <li><b>PENDING_APPROVAL 直接拒绝</b>：绕过审批直接调这个方法是非法路径，
 *       必须在状态机入口拦住，而不是指望调用方自觉。</li>
 *   <li><b>QUEUED → RUNNING 用 CAS</b>：并发下只有一个人能抢到执行权，
 *       另一个人拿不到就重读状态给出明确结果。</li>
 *   <li><b>执行失败也要落 FAILED</b>：审批通过 ≠ 执行成功；抛异常/端口返回失败
 *       都要把状态落成 FAILED，不能停在 RUNNING。</li>
 * </ol>
 *
 * @author luyan
 */
public class HarnessExecutionService {

    private final ITaskRepository repository;
    private final ITaskExecutionPort executionPort;

    public HarnessExecutionService(ITaskRepository repository, ITaskExecutionPort executionPort) {
        this.repository = repository;
        this.executionPort = executionPort;
    }

    /**
     * 执行一个会话对应的任务。
     *
     * @throws IllegalStateException 任务处于不允许执行的阶段（待审批 / 正在执行 / 已失败）
     */
    public TaskExecutionResult executeSession(String sessionId) {
        HarnessTask task = repository.findBySessionId(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("任务不存在: " + sessionId));

        if (task.status() == HarnessStatus.PENDING_APPROVAL) {
            throw new IllegalStateException("任务待审批，不能直接执行: " + sessionId);
        }
        if (task.status() == HarnessStatus.COMPLETED) {
            // 幂等：重复执行已完成的会话，返回当前状态而不是再跑一遍
            return new TaskExecutionResult(sessionId, HarnessStatus.COMPLETED, null, null);
        }
        if (task.status() == HarnessStatus.RUNNING) {
            throw new IllegalStateException("任务正在执行: " + sessionId);
        }
        if (task.status() == HarnessStatus.FAILED) {
            throw new IllegalStateException("任务已失败，不能重复执行: " + sessionId);
        }

        // QUEUED → RUNNING：CAS，抢不到执行权说明别人推进了
        if (!repository.transition(sessionId, HarnessStatus.QUEUED, HarnessStatus.RUNNING)) {
            HarnessTask latest = repository.findBySessionId(sessionId)
                    .orElseThrow(() -> new IllegalArgumentException("任务不存在: " + sessionId));
            if (latest.status() == HarnessStatus.COMPLETED) {
                return new TaskExecutionResult(sessionId, HarnessStatus.COMPLETED, null, null);
            }
            throw new IllegalStateException("任务状态已变为 " + latest.status() + "，本次执行未启动");
        }

        try {
            TaskExecutionOutcome outcome = executionPort.execute(
                    sessionId, task.prompt(), task.enabledTools());
            if (outcome != null && outcome.success()) {
                repository.transition(sessionId, HarnessStatus.RUNNING, HarnessStatus.COMPLETED);
                return new TaskExecutionResult(sessionId, HarnessStatus.COMPLETED, outcome.content(), null);
            }
            String error = outcome == null ? "执行器返回空结果" : outcome.error();
            repository.transition(sessionId, HarnessStatus.RUNNING, HarnessStatus.FAILED);
            return new TaskExecutionResult(sessionId, HarnessStatus.FAILED, null, error);
        } catch (RuntimeException e) {
            // 执行端口抛异常：状态必须落到 FAILED，不能永远卡在 RUNNING
            repository.transition(sessionId, HarnessStatus.RUNNING, HarnessStatus.FAILED);
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return new TaskExecutionResult(sessionId, HarnessStatus.FAILED, null, "执行异常: " + message);
        }
    }
}
