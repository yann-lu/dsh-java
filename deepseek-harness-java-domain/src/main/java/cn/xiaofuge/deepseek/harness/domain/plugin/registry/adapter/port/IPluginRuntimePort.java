package cn.xiaofuge.deepseek.harness.domain.plugin.registry.adapter.port;

import java.util.List;

/**
 * 插件运行时端口：由基础设施实现真正的加载/注册/注销/运行。
 */
public interface IPluginRuntimePort {

    record ActivationResult(boolean success, String message, List<String> tools) {
        public ActivationResult {
            tools = tools == null ? List.of() : List.copyOf(tools);
        }
    }

    ActivationResult activate(String pluginId, String runtimeType, String sourcePath, String entrypoint);

    void deactivate(String pluginId);

    String run(String pluginId);

    List<String> providedTools(String pluginId);
}
