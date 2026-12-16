package cn.xiaofuge.deepseek.harness.api.dto;

import java.util.List;

/**
 * 提交任务响应：免审批任务返回时已是 COMPLETED / FAILED；需审批的停在 PENDING_APPROVAL。
 *
 * @author luyan
 */
public record TaskSubmitResponseDTO(
        String taskId,
        String sessionId,
        String status,
        List<String> enabledTools,
        String content,
        String error
) {
}
