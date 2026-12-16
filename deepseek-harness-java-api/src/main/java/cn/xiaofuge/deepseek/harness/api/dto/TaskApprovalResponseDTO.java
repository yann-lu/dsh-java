package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 任务审批结果。
 *
 * @author luyan
 */
public record TaskApprovalResponseDTO(
        String sessionId,
        String status,
        String content,
        String error
) {
}
