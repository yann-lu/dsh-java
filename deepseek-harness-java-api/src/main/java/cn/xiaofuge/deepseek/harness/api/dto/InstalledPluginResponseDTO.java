package cn.xiaofuge.deepseek.harness.api.dto;

import java.time.Instant;

/**
 * 已安装插件响应。
 */
public record InstalledPluginResponseDTO(
        String pluginId,
        String displayName,
        String pluginVersion,
        String runtimeType,
        String installMode,
        String status,
        String sourcePath,
        String entrypoint,
        Instant installedAt
) {
}
