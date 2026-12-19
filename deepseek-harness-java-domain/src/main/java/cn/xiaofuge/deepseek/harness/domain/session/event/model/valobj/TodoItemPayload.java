package cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj;

/**
 * 单条待办事件载荷。
 *
 * @param content 待办内容
 * @param status  pending / in_progress / completed
 *
 * @author luyan
 */
public record TodoItemPayload(String content, String status) {
}
