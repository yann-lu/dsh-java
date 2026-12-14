package cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj;

/**
 * 一次工具调用的请求侧事实：模型要调谁、参数是什么。
 *
 * @param turn      所属轮次
 * @param step      所属步（ReAct 的每一步）
 * @param callId    模型给的调用 ID，回填结果时用它对应
 * @param name      工具名
 * @param arguments 模型吐的 JSON 字符串（未必是合法 JSON，执行器负责兜底）
 *
 * @author luyan
 */
public record ToolCallPayload(long turn, long step, String callId, String name, String arguments) {
}
