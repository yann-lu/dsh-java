package cn.xiaofuge.deepseek.harness.domain.spi;

import java.util.Map;
import java.util.Optional;

/**
 * 插件运行时配置存储：运行时覆盖值 → 宿主基础配置 → 插件默认值。
 */
public interface PluginConfigStore {

    Optional<String> get(String pluginId, String key);

    Map<String, String> getAll(String pluginId);

    void setOverride(String pluginId, String key, String value);

    void removeOverride(String pluginId, String key);

    void clearOverrides(String pluginId);

    void setDefaults(String pluginId, Map<String, String> defaults);
}
