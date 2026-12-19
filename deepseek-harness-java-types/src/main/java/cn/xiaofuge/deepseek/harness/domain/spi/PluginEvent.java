package cn.xiaofuge.deepseek.harness.domain.spi;

import java.time.Instant;

/**
 * 插件事件总线上的不可变事件信封。
 */
public record PluginEvent(String source, String name, Object payload, Instant timestamp) {

    public PluginEvent {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("source must be non-blank");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must be non-blank");
        }
        timestamp = timestamp != null ? timestamp : Instant.now();
    }
}
