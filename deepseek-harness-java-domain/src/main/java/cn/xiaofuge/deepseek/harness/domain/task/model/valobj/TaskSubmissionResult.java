package cn.xiaofuge.deepseek.harness.domain.task.model.valobj;

import java.util.List;

/**
 * 提交任务的响应视图。
 *
 * @param taskId       任务标识
 * @param sessionId    会话标识（后续审批 / 查询用）
 * @param status       提交后的状态：COMPLETED / FAILED / PENDING_APPROVAL / QUEUED
 * @param enabledTools 实际启用的工具集合
 * @param content      执行成功时的回复正文
 * @param error        执行失败时的原因
 *
 * @author luyan
 */
public record TaskSubmissionResult(
        String taskId,
        String sessionId,
        HarnessStatus status,
        List<String> enabledTools,
        String content,
        String error
) {
}
