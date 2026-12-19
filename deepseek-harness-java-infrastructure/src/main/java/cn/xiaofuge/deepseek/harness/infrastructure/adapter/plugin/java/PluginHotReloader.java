package cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.java;

import cn.xiaofuge.deepseek.harness.domain.plugin.IPluginRegistryService;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.entity.HarnessPluginEntity;

/**
 * 插件热重载器：重新激活即重新读取制品（旧工具注销 → 新工具注册）。
 */
public class PluginHotReloader {

    private final IPluginRegistryService registryService;

    public PluginHotReloader(IPluginRegistryService registryService) {
        this.registryService = registryService;
    }

    public HarnessPluginEntity reload(String pluginId) {
        return registryService.activate(pluginId);
    }
}
