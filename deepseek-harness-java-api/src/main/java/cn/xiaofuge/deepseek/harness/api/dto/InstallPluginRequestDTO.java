package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 安装插件请求。
 */
public record InstallPluginRequestDTO(
        String pluginId,
        String displayName,
        String pluginVersion,
        String runtimeType,
        String sourcePath,
        String entrypoint
) {
}
