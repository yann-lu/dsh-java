package cn.xiaofuge.deepseek.harness.domain.spi;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;

import java.util.Optional;

/**
 * 插件加载期间获得的稳定注册边界；宿主持有所有注册项并在停止时逆序回收。
 */
public interface PluginContext {

    String pluginId();

    /** 注册工具；完整工具名会被宿主限定为 plugin__&lt;pluginId&gt;__&lt;toolName&gt;。 */
    AutoCloseable registerTool(ToolDefinition tool);

    /** 注册必须在关闭插件 ClassLoader 前释放的资源。 */
    void registerDisposer(AutoCloseable disposer);

    AutoCloseable subscribe(String eventName, PluginEventHandler handler);

    void emit(String eventName, Object payload);

    AutoCloseable registerHook(String hookPoint, PluginHook hook);

    Optional<String> getConfig(String key);

    default String getConfig(String key, String defaultValue) {
        return getConfig(key).orElse(defaultValue);
    }

    /** 注册插件贡献的系统提示词段落（段落名自动加 plugin__&lt;pluginId&gt;__ 前缀）。 */
    AutoCloseable registerSystemPrompt(String name, int order, String text);
}
