package cn.xiaofuge.deepseek.harness.domain.task.service;

import cn.xiaofuge.deepseek.harness.domain.task.adapter.repository.ITaskRepository;
import cn.xiaofuge.deepseek.harness.domain.task.execution.adapter.port.ITaskExecutionPort;
import cn.xiaofuge.deepseek.harness.domain.task.execution.adapter.port.ITaskExecutionPort.TaskExecutionOutcome;
import cn.xiaofuge.deepseek.harness.domain.task.model.entity.HarnessTask;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.HarnessStatus;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.SubmitTaskCommand;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.TaskExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.TaskSubmissionResult;
import cn.xiaofuge.deepseek.harness.domain.tool.service.PermissionMatrix;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第 08 站状态机测试：所有验收点都在这一份里。
 *
 * <p>用内存假仓储（CAS 语义照抄 SQL 的 {@code WHERE status = from}）+ 假执行端口，
 * 不碰 MySQL、不调模型，只验证状态流转本身。</p>
 */
class TaskLifecycleTest {

    private static final PermissionMatrix MATRIX =
            PermissionMatrix.of(List.of("shell_execute", "fs_write"));

    private final FakeTaskRepository repo = new FakeTaskRepository();
    private final RecordingExecutionPort port = new RecordingExecutionPort();
    private final HarnessExecutionService executionService = new HarnessExecutionService(repo, port);
    private final TaskSubmissionService submissionService =
            new TaskSubmissionService(repo, MATRIX, executionService);
    private final TaskApprovalService approvalService =
            new TaskApprovalService(repo, executionService);

    @Test
    void submitWithoutApprovalTools_runsToCompleted() {
        TaskSubmissionResult result = submissionService.submit(
                new SubmitTaskCommand("web", "用一句话说明 ReAct", "default", null));

        assertEquals(HarnessStatus.COMPLETED, result.status());
        assertEquals(List.of("fs_read"), result.enabledTools(), "默认工具是安全集，不含需审批工具");
        assertEquals("mock 回复", result.content());
        assertEquals(1, port.calls.get(), "免审批任务提交即执行一次");
        assertEquals(HarnessStatus.COMPLETED, repo.findBySessionId(result.sessionId()).orElseThrow().status());
    }

    @Test
    void submitWithShellTool_stopsAtPendingApproval_andDoesNotExecute() {
        TaskSubmissionResult result = submissionService.submit(
                new SubmitTaskCommand("web", "跑个命令", "default", List.of("shell_execute")));

        assertEquals(HarnessStatus.PENDING_APPROVAL, result.status());
        assertEquals(List.of("shell_execute"), result.enabledTools());
        assertEquals(0, port.calls.get(), "待审批的任务绝对不能执行");
        assertEquals(1, approvalService.listPendingApprovals(10).size());
    }

    @Test
    void executeSession_onPendingApproval_throws() {
        TaskSubmissionResult result = submissionService.submit(
                new SubmitTaskCommand("web", "跑个命令", "default", List.of("shell_execute")));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> executionService.executeSession(result.sessionId()));
        assertTrue(error.getMessage().contains("待审批"), error.getMessage());
        assertEquals(0, port.calls.get());
    }

    @Test
    void approvePending_movesToQueuedAndCompletes() {
        TaskSubmissionResult submitted = submissionService.submit(
                new SubmitTaskCommand("web", "跑个命令", "default", List.of("shell_execute")));

        TaskExecutionResult approved = approvalService.approve(submitted.sessionId());

        assertEquals(HarnessStatus.COMPLETED, approved.status());
        assertEquals(1, port.calls.get());
        assertEquals(HarnessStatus.COMPLETED, repo.findBySessionId(submitted.sessionId()).orElseThrow().status());

        // 重复审批：幂等，返回当前状态，不再执行第二次
        TaskExecutionResult again = approvalService.approve(submitted.sessionId());
        assertEquals(HarnessStatus.COMPLETED, again.status());
        assertEquals(1, port.calls.get(), "重复审批不能触发重复执行");
    }

    @Test
    void executionFailure_landsFailedWithReason() {
        port.mode = "fail";
        TaskSubmissionResult result = submissionService.submit(
                new SubmitTaskCommand("web", "会失败的任务", "default", null));

        assertEquals(HarnessStatus.FAILED, result.status());
        assertEquals("模型返回了错误", result.error());
        assertEquals(HarnessStatus.FAILED, repo.findBySessionId(result.sessionId()).orElseThrow().status());

        // 失败是终态：既不能重新执行，也不能再审批
        assertThrows(IllegalStateException.class, () -> executionService.executeSession(result.sessionId()));
        assertThrows(IllegalStateException.class, () -> approvalService.approve(result.sessionId()));
    }

    @Test
    void executionThrows_landsFailedInsteadOfStuckRunning() {
        port.mode = "throw";
        TaskSubmissionResult result = submissionService.submit(
                new SubmitTaskCommand("web", "会炸的任务", "default", null));

        assertEquals(HarnessStatus.FAILED, result.status());
        assertTrue(result.error().contains("执行异常"), result.error());
        assertEquals(HarnessStatus.FAILED, repo.findBySessionId(result.sessionId()).orElseThrow().status(),
                "端口抛异常也必须落 FAILED，不能停在 RUNNING");
    }

    @Test
    void executeCompleted_isIdempotent() {
        TaskSubmissionResult result = submissionService.submit(
                new SubmitTaskCommand("web", "一句话", "default", null));
        assertEquals(HarnessStatus.COMPLETED, result.status());

        TaskExecutionResult again = executionService.executeSession(result.sessionId());
        assertEquals(HarnessStatus.COMPLETED, again.status());
        assertEquals(1, port.calls.get(), "已完成的会话重复执行不能再跑一遍");
    }

    @Test
    void executeRunning_isRejected() {
        HarnessTask task = new HarnessTask("t-1", "s-1", "p", List.of("fs_read"),
                HarnessStatus.QUEUED, Instant.now(), "web", "default");
        repo.save(task);
        assertTrue(repo.transition("s-1", HarnessStatus.QUEUED, HarnessStatus.RUNNING));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> executionService.executeSession("s-1"));
        assertTrue(error.getMessage().contains("正在执行"), error.getMessage());
    }

    @Test
    void submitValidation_rejectsBadInput() {
        assertThrows(IllegalArgumentException.class, () -> submissionService.submit(
                new SubmitTaskCommand("web", "  ", null, null)));
        assertThrows(IllegalArgumentException.class, () -> submissionService.submit(
                new SubmitTaskCommand("", "hi", null, null)));
        IllegalArgumentException unknownTool = assertThrows(IllegalArgumentException.class,
                () -> submissionService.submit(new SubmitTaskCommand("web", "hi", null, List.of("fs_delete"))));
        assertTrue(unknownTool.getMessage().contains("未知工具"), unknownTool.getMessage());
    }

    @Test
    void statusMachine_rules() {
        assertTrue(HarnessStatus.QUEUED.canTransitionTo(HarnessStatus.RUNNING));
        assertTrue(HarnessStatus.RUNNING.canTransitionTo(HarnessStatus.COMPLETED));
        assertTrue(HarnessStatus.RUNNING.canTransitionTo(HarnessStatus.FAILED));
        assertTrue(HarnessStatus.PENDING_APPROVAL.canTransitionTo(HarnessStatus.QUEUED));
        assertFalse(HarnessStatus.PENDING_APPROVAL.canTransitionTo(HarnessStatus.RUNNING),
                "待审批不能直接跳到 RUNNING——这是防绕过的状态机层");
        assertFalse(HarnessStatus.COMPLETED.canTransitionTo(HarnessStatus.RUNNING), "终态不可迁出");
        assertFalse(HarnessStatus.CREATED.canTransitionTo(HarnessStatus.RUNNING));
    }

    // ── 测试替身 ─────────────────────────────────────────────────

    /** 内存任务仓储：transition 照抄 SQL 的 CAS 语义。 */
    private static final class FakeTaskRepository implements ITaskRepository {
        private final Map<String, HarnessTask> bySession = new ConcurrentHashMap<>();

        @Override
        public void save(HarnessTask task) {
            bySession.put(task.sessionId(), task);
        }

        @Override
        public Optional<HarnessTask> findBySessionId(String sessionId) {
            return Optional.ofNullable(bySession.get(sessionId));
        }

        @Override
        public boolean transition(String sessionId, HarnessStatus from, HarnessStatus to) {
            HarnessTask current = bySession.get(sessionId);
            if (current == null || current.status() != from) {
                return false;
            }
            bySession.put(sessionId, current.withStatus(to));
            return true;
        }

        @Override
        public List<HarnessTask> findByStatus(HarnessStatus status, int limit) {
            return bySession.values().stream()
                    .filter(t -> t.status() == status)
                    .sorted(Comparator.comparing(HarnessTask::submittedAt).reversed())
                    .limit(limit)
                    .toList();
        }
    }

    /** 记录调用次数；mode 控成功/失败/抛异常。 */
    private static final class RecordingExecutionPort implements ITaskExecutionPort {
        final AtomicInteger calls = new AtomicInteger();
        volatile String mode = "ok";

        @Override
        public TaskExecutionOutcome execute(String sessionId, String prompt, List<String> enabledTools) {
            calls.incrementAndGet();
            if ("throw".equals(mode)) {
                throw new RuntimeException("模拟端口崩溃");
            }
            if ("fail".equals(mode)) {
                return TaskExecutionOutcome.fail("模型返回了错误");
            }
            return TaskExecutionOutcome.ok("mock 回复");
        }
    }
}
