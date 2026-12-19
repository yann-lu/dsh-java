package cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin;

import cn.xiaofuge.deepseek.harness.domain.plugin.registry.adapter.port.IPluginRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.valobj.PluginRuntimeTypeEnumVO;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.java.JavaPluginRuntimeManager;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 插件运行时路由：JAVA_NATIVE → JavaPluginRuntimeManager；DSH_NODE_BRIDGE → NodeBridgeRuntimeManager。
 */
public class CompositePluginRuntimePort implements IPluginRuntimePort {

    private final JavaPluginRuntimeManager javaManager;
    private final NodeBridgeRuntimeManager nodeManager;
    private final Map<String, PluginRuntimeTypeEnumVO> types = new ConcurrentHashMap<>();

    public CompositePluginRuntimePort(JavaPluginRuntimeManager javaManager,
                                      NodeBridgeRuntimeManager nodeManager) {
        this.javaManager = javaManager;
        this.nodeManager = nodeManager;
    }

    @Override
    public ActivationResult activate(String pluginId, String runtimeType, String sourcePath, String entrypoint) {
        PluginRuntimeTypeEnumVO type = PluginRuntimeTypeEnumVO.fromCode(runtimeType);
        ActivationResult result = switch (type) {
            case JAVA_NATIVE -> javaManager.activate(pluginId, runtimeType, sourcePath, entrypoint);
            case DSH_NODE_BRIDGE -> nodeManager.activate(pluginId, runtimeType, sourcePath, entrypoint);
            default -> throw new IllegalArgumentException("插件运行时暂不支持: " + type);
        };
        types.put(pluginId, type);
        return result;
    }

    @Override
    public void deactivate(String pluginId) {
        PluginRuntimeTypeEnumVO type = types.remove(pluginId);
        javaManager.deactivate(pluginId);
        nodeManager.deactivate(pluginId);
        if (type == null) {
            // 两边 deactivate 都是幂等的（找不到就返回），真激活过的类型会各扫一遍
            return;
        }
    }

    @Override
    public String run(String pluginId) {
        PluginRuntimeTypeEnumVO type = types.get(pluginId);
        if (type == PluginRuntimeTypeEnumVO.DSH_NODE_BRIDGE) {
            return nodeManager.run(pluginId);
        }
        return javaManager.run(pluginId);
    }

    @Override
    public List<String> providedTools(String pluginId) {
        PluginRuntimeTypeEnumVO type = types.get(pluginId);
        if (type == PluginRuntimeTypeEnumVO.DSH_NODE_BRIDGE) {
            return nodeManager.providedTools(pluginId);
        }
        return javaManager.providedTools(pluginId);
    }
}
