package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 工作流事件响应。
 *
 * @author luyan
 */
public record WorkflowEventResponseDTO(
        String runId,
        String event,
        String status,
        String output,
        String error
) {
}
