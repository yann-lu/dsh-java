package cn.xiaofuge.deepseek.harness.domain.tool.hook;

import java.util.Map;

/**
 * 交给 Hook 的事件：在哪个点、哪个工具、什么参数、什么结果。
 *
 * <p>用一个 record 兜住所有点，而不是每个 HookPoint 一个参数类——Hook 是横切关注点，
 * 它本来就是「什么都要看一点」。用不到的字段就是 null，handler 自己按 point 决定读哪些。</p>
 *
 * @param point     触发点
 * @param toolName  工具名（非工具类事件为 null）
 * @param arguments 工具参数（可能为空）
 * @param result    工具结果文本（只有 POST 阶段有）
 * @param error     工具是否失败（只有 POST 阶段有意义）
 *
 * @author luyan
 */
public record HookEvent(
        HookPoint point,
        String toolName,
        Map<String, Object> arguments,
        String result,
        boolean error
) {
    public HookEvent {
        arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
    }

    public static HookEvent tool(HookPoint point, String toolName, Map<String, Object> arguments) {
        return new HookEvent(point, toolName, arguments, null, false);
    }

    public static HookEvent toolResult(String toolName, Map<String, Object> arguments,
                                       String result, boolean error) {
        return new HookEvent(HookPoint.POST_TOOL_USE, toolName, arguments, result, error);
    }
}
