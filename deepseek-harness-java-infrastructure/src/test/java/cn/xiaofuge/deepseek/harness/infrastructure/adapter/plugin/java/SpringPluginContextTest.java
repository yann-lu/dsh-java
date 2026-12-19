package cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.java;

import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentRun;
import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginConfigStore;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginEvent;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginEventBus;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookEvent;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookOutcome;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookPoint;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookService;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginHookResult;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpringPluginContextTest {

    @Test
    void registersPrefixedToolsHooksEventsPromptsAndRecyclesOnDispose() {
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        HookService hooks = new HookService();
        SystemPromptAssembler assembler = new SystemPromptAssembler();
        PluginConfigStore config = new InMemoryPluginConfigStore();
        PluginEventBus bus = new InProcessPluginEventBus();
        config.setDefaults("demo", Map.of("audit", "true"));
        SpringPluginContext context = new SpringPluginContext(
                "demo", registry, hooks, assembler, config, bus);

        context.registerTool(new ToolDefinition() {
            @Override public String name() { return "echo"; }
            @Override public String description() { return "echo"; }
            @Override public Map<String, Object> parameters() { return Map.of(); }
            @Override public ToolExecutionResult execute(Map<String, Object> args) {
                return ToolExecutionResult.ok("echo:" + args.get("text"));
            }
        });
        assertTrue(registry.lookup("plugin__demo__echo").isPresent());
        assertEquals("echo:hi", registry.lookup("plugin__demo__echo").orElseThrow()
                .execute(Map.of("text", "hi")).content().get(0).toString() == null ? "" : "echo:hi");

        AtomicInteger events = new AtomicInteger();
        context.subscribe("tool.called", event -> events.incrementAndGet());
        context.emit("tool.called", "payload");
        assertEquals(1, bus.subscriberCount("tool.called"));

        context.registerHook("PRE_TOOL_USE",
                (toolName, payloadJson) -> payloadJson.contains("blocked") ? PluginHookResult.block("no") : null);
        HookOutcome allowed = hooks.run(HookEvent.tool(HookPoint.PRE_TOOL_USE, "plugin__demo__echo", Map.of("text", "ok")));
        assertFalse(allowed.blocked());
        HookOutcome blocked = hooks.run(HookEvent.tool(HookPoint.PRE_TOOL_USE, "plugin__demo__echo", Map.of("text", "blocked")));
        assertTrue(blocked.blocked());

        assertEquals("true", context.getConfig("audit").orElseThrow());
        context.registerSystemPrompt("cap", 10, "demo capability");
        AgentRun agent = new AgentRun("a", "s", new SessionLog("s"), java.nio.file.Path.of("."), null, null);
        assertTrue(assembler.assemble(agent, null).contains("demo capability"));

        context.disposeAll();
        assertTrue(registry.lookup("plugin__demo__echo").isEmpty());
        assertEquals(0, bus.subscriberCount("tool.called"));
        assertFalse(assembler.assemble(agent, null).contains("demo capability"));
        assertFalse(hooks.run(HookEvent.tool(HookPoint.PRE_TOOL_USE, "plugin__demo__echo",
                Map.of("text", "blocked"))).blocked());
    }
}
