package cn.xiaofuge.deepseek.harness.domain.spi;

/**
 * 插件 Hook 回调。
 */
@FunctionalInterface
public interface PluginHook {

    /**
     * @param toolName 当前工具名（非工具 Hook 可为 null）
     * @param payloadJson JSON 序列化后的事件负载
     * @return Hook 结果；null 等价于无意见
     */
    PluginHookResult execute(String toolName, String payloadJson);
}
