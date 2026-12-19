package cn.xiaofuge.deepseek.harness.domain.spi;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;

import java.util.List;

/**
 * Java 原生 Harness 插件 SPI 入口。
 */
public interface JavaHarnessPlugin {

    String pluginId();

    default List<ToolDefinition> tools() {
        return List.of();
    }

    default void configure(PluginContext context) {
        for (ToolDefinition tool : tools()) {
            context.registerTool(tool);
        }
    }

    default void onStart() {
    }

    default void onStop() {
    }
}
