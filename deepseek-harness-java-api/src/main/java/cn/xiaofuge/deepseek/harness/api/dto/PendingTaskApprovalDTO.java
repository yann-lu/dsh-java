package cn.xiaofuge.deepseek.harness.api.dto;

import java.util.List;

/**
 * 待审批任务（提交期审批的待办条目）。
 *
 * @author luyan
 */
public record PendingTaskApprovalDTO(
        String taskId,
        String sessionId,
        String prompt,
        List<String> enabledTools,
        String profileCode,
        String submittedAt
) {
}
