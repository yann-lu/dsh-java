package cn.xiaofuge.deepseek.harness.api.dto;

import java.util.Map;

/**
 * 一条待人工裁决的工具调用。
 *
 * <p>给前端轮询用的视图：它要知道「谁在等、等的是什么、什么时候开始等的」。
 * 不含任何内部句柄（Future/线程），那些不该穿过 HTTP 边界。</p>
 *
 * @param approvalId    裁决时回传的标识
 * @param sessionId     所属会话
 * @param toolName      工具名
 * @param displayCommand 人类可读的摘要（命令/路径）
 * @param arguments     完整参数（前端详情页用）
 * @param createdAt     进入待决的时间（ISO-8601）
 *
 * @author luyan
 */
public record PendingApprovalDTO(
        String approvalId,
        String sessionId,
        String toolName,
        String displayCommand,
        Map<String, Object> arguments,
        String createdAt
) {
}
