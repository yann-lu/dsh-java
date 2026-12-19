package cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.java;

import cn.xiaofuge.deepseek.harness.domain.spi.PluginConfigStore;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版插件配置存储（运行时覆盖值 → 基础配置/默认值）。重启即丢。
 */
public class InMemoryPluginConfigStore implements PluginConfigStore {

    private final Map<String, Map<String, String>> overrides = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> defaults = new ConcurrentHashMap<>();

    @Override
    public Optional<String> get(String pluginId, String key) {
        Map<String, String> override = overrides.getOrDefault(pluginId, Map.of());
        if (override.containsKey(key)) {
            return Optional.ofNullable(override.get(key));
        }
        return Optional.ofNullable(defaults.getOrDefault(pluginId, Map.of()).get(key));
    }

    @Override
    public Map<String, String> getAll(String pluginId) {
        Map<String, String> merged = new ConcurrentHashMap<>(defaults.getOrDefault(pluginId, Map.of()));
        merged.putAll(overrides.getOrDefault(pluginId, Map.of()));
        return Map.copyOf(merged);
    }

    @Override
    public void setOverride(String pluginId, String key, String value) {
        overrides.computeIfAbsent(pluginId, id -> new ConcurrentHashMap<>()).put(key, value);
    }

    @Override
    public void removeOverride(String pluginId, String key) {
        overrides.getOrDefault(pluginId, Map.of()).remove(key);
    }

    @Override
    public void clearOverrides(String pluginId) {
        overrides.remove(pluginId);
    }

    @Override
    public void setDefaults(String pluginId, Map<String, String> values) {
        if (values == null) {
            return;
        }
        defaults.computeIfAbsent(pluginId, id -> new ConcurrentHashMap<>()).putAll(values);
    }
}
