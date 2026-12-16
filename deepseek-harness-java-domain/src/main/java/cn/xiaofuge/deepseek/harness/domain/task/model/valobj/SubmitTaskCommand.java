package cn.xiaofuge.deepseek.harness.domain.task.model.valobj;

import java.util.List;

/**
 * 提交任务的原始请求（已经过 HTTP 层解析，领域不关心 JSON）。
 *
 * @param profileCode 执行画像（web / cli / api…），必填
 * @param prompt      用户提示词，必填
 * @param workspaceId 工作区标识；为空按 "default"
 * @param tools       希望启用的工具名；为空按安全默认集（不含需审批工具）
 *
 * @author luyan
 */
public record SubmitTaskCommand(
        String profileCode,
        String prompt,
        String workspaceId,
        List<String> tools
) {
}
