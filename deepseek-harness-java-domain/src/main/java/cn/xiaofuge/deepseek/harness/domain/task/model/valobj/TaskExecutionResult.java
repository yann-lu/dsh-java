package cn.xiaofuge.deepseek.harness.domain.task.model.valobj;

/**
 * 一次任务执行的结果。
 *
 * @param sessionId 会话
 * @param status    最终状态：COMPLETED / FAILED
 * @param content   成功时的回复正文
 * @param error     失败时的原因
 *
 * @author luyan
 */
public record TaskExecutionResult(
        String sessionId,
        HarnessStatus status,
        String content,
        String error
) {
}
