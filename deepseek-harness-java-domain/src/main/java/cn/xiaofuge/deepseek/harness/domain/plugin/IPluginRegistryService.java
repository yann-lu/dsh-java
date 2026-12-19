package cn.xiaofuge.deepseek.harness.domain.plugin;

import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.entity.HarnessPluginEntity;

import java.util.List;
import java.util.Optional;

/**
 * 插件注册表服务接口（安装/激活/停用/启用/卸载/查询）。
 */
public interface IPluginRegistryService {

    HarnessPluginEntity install(String pluginId, String displayName, String pluginVersion,
                                String runtimeType, String sourcePath, String entrypoint);

    HarnessPluginEntity activate(String pluginId);

    String run(String pluginId);

    HarnessPluginEntity disable(String pluginId);

    HarnessPluginEntity enable(String pluginId);

    HarnessPluginEntity uninstall(String pluginId);

    List<HarnessPluginEntity> list();

    Optional<HarnessPluginEntity> status(String pluginId);

    List<String> toolsOf(String pluginId);
}
