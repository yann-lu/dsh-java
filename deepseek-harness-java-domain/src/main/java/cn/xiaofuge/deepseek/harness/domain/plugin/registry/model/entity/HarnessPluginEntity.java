package cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.entity;

import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.valobj.PluginInstallStatusEnumVO;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.valobj.PluginRuntimeTypeEnumVO;

import java.time.Instant;

/**
 * 插件安装记录（内存版；重启不保留）。
 *
 * @param pluginId 插件 ID
 * @param displayName 展示名
 * @param pluginVersion 版本
 * @param runtimeType 运行时类型
 * @param installMode 安装方式（默认 HTTP_UPLOAD）
 * @param sourcePath 制品源路径（JAR 或插件目录）
 * @param entrypoint 入口（Java 类全限定名或 Node 入口脚本）
 * @param status 安装态
 * @param installedAt 安装时间
 */
public record HarnessPluginEntity(
        String pluginId,
        String displayName,
        String pluginVersion,
        PluginRuntimeTypeEnumVO runtimeType,
        String installMode,
        String sourcePath,
        String entrypoint,
        PluginInstallStatusEnumVO status,
        Instant installedAt
) {
    public HarnessPluginEntity withStatus(PluginInstallStatusEnumVO next) {
        return new HarnessPluginEntity(pluginId, displayName, pluginVersion, runtimeType,
                installMode, sourcePath, entrypoint, next, installedAt);
    }
}
