package cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin;

import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.adapter.port.IPluginRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginConfigStore;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginEventBus;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookService;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.java.SpringPluginContext;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Node Bridge 插件运行时：启动 sidecar → tools/list → 注册 plugin__&lt;id&gt;__&lt;tool&gt; → 停止时回收进程。
 */
public class NodeBridgeRuntimeManager implements IPluginRuntimePort {

    private record Handle(JsonRpcPluginToolBridge bridge, SpringPluginContext context, List<String> tools) {
    }

    private final InMemoryToolRegistry sharedRegistry;
    private final HookService hookService;
    private final SystemPromptAssembler promptAssembler;
    private final PluginConfigStore configStore;
    private final PluginEventBus eventBus;
    private final Map<String, Handle> active = new ConcurrentHashMap<>();

    public NodeBridgeRuntimeManager(InMemoryToolRegistry sharedRegistry,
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
        deactivate(pluginId);
        JsonRpcPluginToolBridge bridge = new JsonRpcPluginToolBridge();
        SpringPluginContext context = null;
        try {
            bridge.start(Path.of(sourcePath), entrypoint);
            List<JsonRpcPluginToolBridge.NodeToolDef> remoteTools = bridge.listTools();
            context = new SpringPluginContext(pluginId, sharedRegistry, hookService,
                    promptAssembler, configStore, eventBus);
            for (JsonRpcPluginToolBridge.NodeToolDef def : remoteTools) {
                context.registerTool(new ToolDefinition() {
                    @Override
                    public String name() {
                        return def.name();
                    }

                    @Override
                    public String description() {
                        return def.description() == null || def.description().isBlank()
                                ? "Node plugin tool: " + def.name() : def.description();
                    }

                    @Override
                    public Map<String, Object> parameters() {
                        return def.inputSchema();
                    }

                    @Override
                    public ToolExecutionResult execute(Map<String, Object> args) {
                        JsonRpcPluginToolBridge.NodeCallResult result = bridge.callTool(def.name(), args);
                        return result.isError()
                                ? ToolExecutionResult.fail(result.text(), "NODE_PLUGIN_ERROR")
                                : ToolExecutionResult.ok(result.text());
                    }
                });
            }
            List<String> tools = context.registeredTools();
            active.put(pluginId, new Handle(bridge, context, tools));
            return new ActivationResult(true, "node bridge activated: " + pluginId, tools);
        } catch (RuntimeException e) {
            if (context != null) {
                context.disposeAll();
            }
            bridge.close();
            throw e;
        }
    }

    @Override
    public void deactivate(String pluginId) {
        Handle handle = active.remove(pluginId);
        if (handle == null) {
            return;
        }
        handle.context().disposeAll();
        handle.bridge().close();
    }

    @Override
    public String run(String pluginId) {
        Handle handle = active.get(pluginId);
        if (handle == null) {
            throw new IllegalStateException("Node 插件未激活: " + pluginId);
        }
        if (!handle.bridge().isAlive()) {
            throw new IllegalStateException("Node 插件进程已退出: " + pluginId);
        }
        return "node bridge running: " + pluginId + " tools=" + handle.tools();
    }

    @Override
    public List<String> providedTools(String pluginId) {
        Handle handle = active.get(pluginId);
        return handle == null ? List.of() : handle.tools();
    }
}
