package cn.xiaofuge.deepseek.harness.cases.task;

import cn.xiaofuge.deepseek.harness.api.dto.PendingTaskApprovalDTO;
import cn.xiaofuge.deepseek.harness.api.dto.SubmitTaskRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.TaskApprovalResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.TaskSubmitResponseDTO;
import cn.xiaofuge.deepseek.harness.domain.task.model.entity.HarnessTask;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.SubmitTaskCommand;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.TaskExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.TaskSubmissionResult;
import cn.xiaofuge.deepseek.harness.domain.task.service.TaskApprovalService;
import cn.xiaofuge.deepseek.harness.domain.task.service.TaskSubmissionService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 任务用例：把 HTTP DTO 翻成领域命令，再把领域结果翻回 DTO。
 *
 * <p>薄壳，不写业务规则——规则都在 {@link TaskSubmissionService} / {@link TaskApprovalService} / 状态机里。</p>
 *
 * @author luyan
 */
@Service
public class HarnessTaskUseCase {

    private final TaskSubmissionService submissionService;
    private final TaskApprovalService approvalService;

    public HarnessTaskUseCase(TaskSubmissionService submissionService, TaskApprovalService approvalService) {
        this.submissionService = submissionService;
        this.approvalService = approvalService;
    }

    public TaskSubmitResponseDTO submit(SubmitTaskRequestDTO request) {
        SubmitTaskCommand command = new SubmitTaskCommand(
                request.profileCode(), request.prompt(), request.workspaceId(), request.tools());
        TaskSubmissionResult result = submissionService.submit(command);
        return new TaskSubmitResponseDTO(
                result.taskId(), result.sessionId(), result.status().name(),
                result.enabledTools(), result.content(), result.error());
    }

    public TaskApprovalResponseDTO approve(String sessionId) {
        TaskExecutionResult result = approvalService.approve(sessionId);
        return new TaskApprovalResponseDTO(
                result.sessionId(), result.status().name(), result.content(), result.error());
    }

    public List<PendingTaskApprovalDTO> pending(int limit) {
        return approvalService.listPendingApprovals(limit).stream()
                .map(task -> new PendingTaskApprovalDTO(
                        task.taskId(), task.sessionId(), task.prompt(), task.enabledTools(),
                        task.profileCode(), task.submittedAt().toString()))
                .toList();
    }
}
