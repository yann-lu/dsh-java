package cn.xiaofuge.deepseek.harness.api.dto;

import java.util.List;

/**
 * 提交任务请求。
 *
 * @param profileCode 执行画像（必填，如 web / cli）
 * @param prompt      提示词（必填）
 * @param workspaceId 工作区标识，可空（默认 default）
 * @param tools       启用的工具名；可空（默认仅 fs_read）；包含需审批工具时任务会停在 PENDING_APPROVAL
 *
 * @author luyan
 */
public record SubmitTaskRequestDTO(
        String profileCode,
        String prompt,
        String workspaceId,
        List<String> tools
) {
}
