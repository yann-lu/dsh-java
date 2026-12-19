package cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.java;

import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.adapter.port.IPluginRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.valobj.PluginRuntimeTypeEnumVO;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginConfigStore;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginEventBus;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookService;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Java 插件运行时管理器：加载 → 创建上下文 → configure/onStart → 登记；
 * 停用时 onStop → 逆序回收注册项 → 关闭 ClassLoader。
 */
public class JavaPluginRuntimeManager implements IPluginRuntimePort {

    private record Handle(JavaPluginLoader.LoadedPlugin loaded,
                          SpringPluginContext context,
                          String runtimeType,
                          String sourcePath,
                          String entrypoint,
                          List<String> tools) {
    }

    private final JavaPluginLoader loader = new JavaPluginLoader();
    private final InMemoryToolRegistry sharedRegistry;
    private final HookService hookService;
    private final SystemPromptAssembler promptAssembler;
    private final PluginConfigStore configStore;
    private final PluginEventBus eventBus;
    private final Map<String, Handle> active = new ConcurrentHashMap<>();

    public JavaPluginRuntimeManager(InMemoryToolRegistry sharedRegistry,
                                    HookService hookService,
                                    SystemPromptAssembler promptAssembler,
                                    PluginConfigStore configStore,
                                    PluginEventBus eventBus) {
        this.sharedRegistry = sharedRegistry;
        this.hookService = hookService;
        this.promptAssembler = promptAssembler;
        this.configStore = configStore;
        this.eventBus = eventBus;
    }

    @Override
    public ActivationResult activate(String pluginId, String runtimeType, String sourcePath, String entrypoint) {
        PluginRuntimeTypeEnumVO type = PluginRuntimeTypeEnumVO.fromCode(runtimeType);
        if (type != PluginRuntimeTypeEnumVO.JAVA_NATIVE) {
            throw new IllegalArgumentException("当前运行时仅支持 JAVA_NATIVE，收到: " + type);
        }
        deactivate(pluginId);
        JavaPluginLoader.LoadedPlugin loaded = null;
        SpringPluginContext context = null;
        try {
            loaded = loader.load(sourcePath, entrypoint);
            if (!pluginId.equals(loaded.plugin().pluginId())) {
                throw new IllegalStateException("pluginId 与插件声明不一致: " + pluginId
                        + " vs " + loaded.plugin().pluginId());
            }
            context = new SpringPluginContext(pluginId, sharedRegistry, hookService,
                    promptAssembler, configStore, eventBus);
            loaded.plugin().configure(context);
            loaded.plugin().onStart();
            List<String> tools = context.registeredTools();
            active.put(pluginId, new Handle(loaded, context, type.name(), sourcePath, entrypoint, tools));
            return new ActivationResult(true, "plugin activated: " + pluginId, tools);
        } catch (RuntimeException e) {
            if (loaded != null) {
                try {
                    loaded.plugin().onStop();
                } catch (RuntimeException ignored) {
                }
            }
            if (context != null) {
                context.disposeAll();
            }
            if (loaded != null && loaded.classLoader() != null) {
                try {
                    loaded.classLoader().close();
                } catch (java.io.IOException ignored) {
                }
            }
            throw e;
        }
    }

    @Override
    public void deactivate(String pluginId) {
        Handle handle = active.remove(pluginId);
        if (handle == null) {
            return;
        }
        try {
            handle.loaded().plugin().onStop();
        } catch (RuntimeException ignored) {
        }
        handle.context().disposeAll();
        try {
            handle.loaded().classLoader().close();
        } catch (java.io.IOException ignored) {
        }
    }

    @Override
    public String run(String pluginId) {
        Handle handle = active.get(pluginId);
        if (handle == null) {
            throw new IllegalStateException("插件未激活: " + pluginId);
        }
        return "plugin running: " + pluginId + " tools=" + handle.tools();
    }

    @Override
    public List<String> providedTools(String pluginId) {
        Handle handle = active.get(pluginId);
        return handle == null ? List.of() : handle.tools();
    }

    /** 热重载：重新读取制品并激活（由注册表 activate 触发或显式调用）。 */
    public ActivationResult reload(String pluginId) {
        Handle handle = active.get(pluginId);
        if (handle == null) {
            throw new IllegalStateException("插件未激活，无法热重载: " + pluginId);
        }
        return activate(pluginId, handle.runtimeType(), handle.sourcePath(), handle.entrypoint());
    }
}
