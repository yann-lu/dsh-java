package cn.xiaofuge.deepseek.harness.domain.plugin.registry.service;

import cn.xiaofuge.deepseek.harness.domain.plugin.IPluginRegistryService;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.adapter.port.IPluginRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.entity.HarnessPluginEntity;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.valobj.PluginInstallStatusEnumVO;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.valobj.PluginRuntimeTypeEnumVO;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 插件注册表服务：维护安装记录与生命周期状态，把真正的加载交给 {@link IPluginRuntimePort}。
 */
public class PluginRegistryService implements IPluginRegistryService {

    private final IPluginRuntimePort runtimePort;
    private final Map<String, HarnessPluginEntity> plugins = new ConcurrentHashMap<>();

    public PluginRegistryService(IPluginRuntimePort runtimePort) {
        this.runtimePort = runtimePort;
    }

    @Override
    public HarnessPluginEntity install(String pluginId, String displayName, String pluginVersion,
                                       String runtimeType, String sourcePath, String entrypoint) {
        if (pluginId == null || pluginId.isBlank()) {
            throw new IllegalArgumentException("pluginId 不能为空");
        }
        String id = pluginId.trim();
        if (plugins.containsKey(id)) {
            throw new IllegalArgumentException("插件已安装: " + id);
        }
        if (sourcePath == null || sourcePath.isBlank() || !Files.exists(Path.of(sourcePath.trim()))) {
            throw new IllegalArgumentException("插件制品不存在: " + sourcePath);
        }
        PluginRuntimeTypeEnumVO type = PluginRuntimeTypeEnumVO.fromCode(runtimeType);
        HarnessPluginEntity entity = new HarnessPluginEntity(
                id,
                displayName == null || displayName.isBlank() ? id : displayName.trim(),
                pluginVersion == null || pluginVersion.isBlank() ? "0.0.0" : pluginVersion.trim(),
                type,
                "HTTP_UPLOAD",
                sourcePath.trim(),
                trimToNull(entrypoint),
                PluginInstallStatusEnumVO.REGISTERED,
                Instant.now());
        plugins.put(id, entity);
        return entity;
    }

    @Override
    public HarnessPluginEntity activate(String pluginId) {
        HarnessPluginEntity entity = require(pluginId);
        // 已激活时先停用再加载：重新读取制品，实现热重载
        if (entity.status() == PluginInstallStatusEnumVO.ACTIVE) {
            runtimePort.deactivate(entity.pluginId());
        }
        try {
            IPluginRuntimePort.ActivationResult result = runtimePort.activate(
                    entity.pluginId(), entity.runtimeType().name(), entity.sourcePath(), entity.entrypoint());
            if (!result.success()) {
                throw new IllegalStateException(result.message());
            }
            HarnessPluginEntity active = entity.withStatus(PluginInstallStatusEnumVO.ACTIVE);
            plugins.put(entity.pluginId(), active);
            return active;
        } catch (RuntimeException e) {
            plugins.put(entity.pluginId(), entity.withStatus(PluginInstallStatusEnumVO.FAILED));
            throw new IllegalStateException("激活插件失败: " + e.getMessage(), e);
        }
    }

    @Override
    public String run(String pluginId) {
        HarnessPluginEntity entity = require(pluginId);
        if (entity.status() != PluginInstallStatusEnumVO.ACTIVE) {
            throw new IllegalStateException("插件未激活: " + pluginId);
        }
        return runtimePort.run(entity.pluginId());
    }

    @Override
    public HarnessPluginEntity disable(String pluginId) {
        HarnessPluginEntity entity = require(pluginId);
        try {
            runtimePort.deactivate(entity.pluginId());
        } catch (RuntimeException ignored) {
            // 注销失败也要把状态置为停用，避免卡死在 ACTIVE
        }
        HarnessPluginEntity disabled = entity.withStatus(PluginInstallStatusEnumVO.DISABLED);
        plugins.put(entity.pluginId(), disabled);
        return disabled;
    }

    @Override
    public HarnessPluginEntity enable(String pluginId) {
        return activate(pluginId);
    }

    @Override
    public HarnessPluginEntity uninstall(String pluginId) {
        HarnessPluginEntity entity = require(pluginId);
        try {
            runtimePort.deactivate(entity.pluginId());
        } catch (RuntimeException ignored) {
            // 未激活或已注销时忽略
        }
        plugins.remove(entity.pluginId());
        return entity.withStatus(PluginInstallStatusEnumVO.UNINSTALLED);
    }

    @Override
    public List<HarnessPluginEntity> list() {
        return plugins.values().stream()
                .sorted(Comparator.comparing(HarnessPluginEntity::pluginId))
                .toList();
    }

    @Override
    public Optional<HarnessPluginEntity> status(String pluginId) {
        return Optional.ofNullable(plugins.get(pluginId));
    }

    @Override
    public List<String> toolsOf(String pluginId) {
        require(pluginId);
        return runtimePort.providedTools(pluginId);
    }

    private HarnessPluginEntity require(String pluginId) {
        if (pluginId == null || pluginId.isBlank()) {
            throw new IllegalArgumentException("pluginId 不能为空");
        }
        HarnessPluginEntity entity = plugins.get(pluginId.trim());
        if (entity == null) {
            throw new IllegalArgumentException("插件未安装: " + pluginId);
        }
        return entity;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
