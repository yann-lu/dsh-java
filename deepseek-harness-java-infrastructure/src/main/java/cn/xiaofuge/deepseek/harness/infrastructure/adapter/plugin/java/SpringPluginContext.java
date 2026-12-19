package cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.java;

import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginConfigStore;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginContext;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginEvent;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginEventBus;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginEventHandler;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginHook;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginHookResult;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookEvent;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookHandler;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookOutcome;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookPoint;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookService;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 宿主插件上下文实现：把插件的注册动作落到宿主的共享工具注册表、
 * Hook 注册表、系统提示词装配器、事件总线与配置存储；停止时逆序回收。
 */
public class SpringPluginContext implements PluginContext {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String pluginId;
    private final InMemoryToolRegistry sharedRegistry;
    private final HookService hookService;
    private final SystemPromptAssembler promptAssembler;
    private final PluginConfigStore configStore;
    private final PluginEventBus eventBus;
    private final List<AutoCloseable> disposers = new CopyOnWriteArrayList<>();
    private final List<String> registeredTools = new CopyOnWriteArrayList<>();

    public SpringPluginContext(String pluginId,
                               InMemoryToolRegistry sharedRegistry,
                               HookService hookService,
                               SystemPromptAssembler promptAssembler,
                               PluginConfigStore configStore,
                               PluginEventBus eventBus) {
        this.pluginId = pluginId;
        this.sharedRegistry = sharedRegistry;
        this.hookService = hookService;
        this.promptAssembler = promptAssembler;
        this.configStore = configStore;
        this.eventBus = eventBus;
    }

    @Override
    public String pluginId() {
        return pluginId;
    }

    @Override
    public AutoCloseable registerTool(ToolDefinition tool) {
        if (tool == null) {
            throw new IllegalArgumentException("tool must not be null");
        }
        PluginToolAdapter adapter = new PluginToolAdapter(pluginId, tool);
        String fullName = adapter.name();
        Runnable unregister = sharedRegistry.register(adapter);
        registeredTools.add(fullName);
        AutoCloseable close = () -> {
            unregister.run();
            registeredTools.remove(fullName);
        };
        disposers.add(close);
        return close;
    }

    @Override
    public void registerDisposer(AutoCloseable disposer) {
        if (disposer != null) {
            disposers.add(disposer);
        }
    }

    @Override
    public AutoCloseable subscribe(String eventName, PluginEventHandler handler) {
        AutoCloseable close = eventBus.subscribe(eventName, pluginId, handler);
        disposers.add(close);
        return close;
    }

    @Override
    public void emit(String eventName, Object payload) {
        eventBus.publish(new PluginEvent(pluginId, eventName, payload, null));
    }

    @Override
    public AutoCloseable registerHook(String hookPoint, PluginHook hook) {
        if (hook == null) {
            throw new IllegalArgumentException("hook must not be null");
        }
        HookPoint point;
        try {
            point = HookPoint.valueOf(hookPoint.trim().toUpperCase());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("unknown hook point: " + hookPoint);
        }
        HookHandler handler = new HookHandler() {
            @Override
            public HookOutcome handle(HookEvent event) {
                if (event.point() != point) {
                    return HookOutcome.allow();
                }
                try {
                    String payloadJson = MAPPER.writeValueAsString(event.arguments());
                    PluginHookResult result = hook.execute(event.toolName(), payloadJson);
                    if (result == null || result.decision().isEmpty()) {
                        return HookOutcome.allow();
                    }
                    String decision = result.decision().get().toUpperCase();
                    String reason = result.reason().orElse("blocked by plugin " + pluginId);
                    if ("BLOCK".equals(decision)) {
                        return HookOutcome.block(reason);
                    }
                    if ("DENY".equals(decision)) {
                        return HookOutcome.deny(reason);
                    }
                    return HookOutcome.allow();
                } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException e) {
                    return HookOutcome.block("plugin hook error: " + e.getMessage());
                }
            }
        };
        Runnable unregister = hookService.register(handler);
        AutoCloseable close = unregister::run;
        disposers.add(close);
        return close;
    }

    @Override
    public Optional<String> getConfig(String key) {
        return configStore.get(pluginId, key);
    }

    @Override
    public AutoCloseable registerSystemPrompt(String name, int order, String text) {
        String fullName = "plugin__" + pluginId + "__" + name;
        AutoCloseable close = promptAssembler.registerSection(fullName,
                (agent, intent) -> text == null ? null : text);
        disposers.add(close);
        return close;
    }

    /** 逆序回收所有注册项；重复调用安全。 */
    public void disposeAll() {
        List<AutoCloseable> copy = new ArrayList<>(disposers);
        disposers.clear();
        for (int i = copy.size() - 1; i >= 0; i--) {
            try {
                copy.get(i).close();
            } catch (Exception ignored) {
                // 单个回收失败不影响其他资源
            }
        }
        eventBus.unsubscribeAll(pluginId);
        registeredTools.clear();
    }

    public List<String> registeredTools() {
        return List.copyOf(registeredTools);
    }

    /** 把插件工具名限定为 plugin__&lt;pluginId&gt;__&lt;toolName&gt;。 */
    private static final class PluginToolAdapter implements ToolDefinition {
        private final String fullName;
        private final ToolDefinition delegate;

        private PluginToolAdapter(String pluginId, ToolDefinition delegate) {
            this.fullName = "plugin__" + pluginId + "__" + delegate.name();
            this.delegate = delegate;
        }

        @Override public String name() { return fullName; }

        @Override public String description() { return delegate.description(); }

        @Override public Map<String, Object> parameters() { return delegate.parameters(); }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            return delegate.execute(args == null ? Map.of() : args);
        }
    }
}
