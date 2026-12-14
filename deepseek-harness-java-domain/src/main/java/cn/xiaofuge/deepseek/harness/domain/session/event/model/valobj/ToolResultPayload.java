package cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj;

/**
 * 一次工具执行的结果侧事实：成功还是失败、回了什么、花了多久。
 *
 * <p>原版这里塞的是整条 Message + error/meta Map；本站压成扁平字段，
 * 因为事件回放只需要「谁、成没成、回了什么」，不需要重建消息对象图。
 *
 * @author luyan
 */
public record ToolResultPayload(
        long turn,
        long step,
        String callId,
        String name,
        boolean error,
        String content,
        long durationMs) {
}
