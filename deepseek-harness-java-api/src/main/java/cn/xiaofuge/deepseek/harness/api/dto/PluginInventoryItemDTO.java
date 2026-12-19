package cn.xiaofuge.deepseek.harness.api.dto;

import java.util.List;

/**
 * 插件清单条目（含运行期注册的工具名）。
 */
public record PluginInventoryItemDTO(
        String pluginId,
        String displayName,
        String pluginVersion,
        String runtimeType,
        String installMode,
        String status,
        String sourcePath,
        String entrypoint,
        List<String> tools
) {
}
