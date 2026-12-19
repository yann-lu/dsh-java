package cn.xiaofuge.deepseek.harness.api.dto;

import java.time.Instant;

/**
 * 插件生命周期操作响应。
 */
public record PluginLifecycleResponseDTO(
        String pluginId,
        String status,
        String message,
        Instant updatedAt
) {
}
