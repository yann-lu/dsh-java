package cn.xiaofuge.plugin.sample;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.spi.AbstractHarnessPlugin;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginContext;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginHookResult;

import java.util.List;
import java.util.Map;

/**
 * 示例插件：天气查询 + 文件摘要；注册提示词、事件订阅与 PRE/POST Hook。
 */
public class SampleToolsPlugin extends AbstractHarnessPlugin {

    public SampleToolsPlugin() {
        super("sample-tools");
    }

    @Override
    public List<ToolDefinition> tools() {
        return toolList(new WeatherQueryTool(), new FileSummaryTool());
    }

    @Override
    public void configure(PluginContext context) {
        super.configure(context);
        context.registerSystemPrompt("capabilities", 10,
                "## Plugin capabilities\n- sample-tools provides weather_query and file_summary tools.");
        context.subscribe("tool.called", event ->
                log.info("[sample-tools] received event: source={}, payload={}", event.source(), event.payload()));
        context.registerHook("PRE_TOOL_USE", (toolName, payloadJson) -> {
            if (toolName != null && toolName.startsWith("plugin__sample-tools__")
                    && payloadJson != null && payloadJson.contains("blocked")) {
                return PluginHookResult.block("blocked by sample-tools audit hook");
            }
            return null;
        });
        context.registerHook("POST_TOOL_USE", (toolName, payloadJson) -> {
            if (toolName != null && toolName.startsWith("plugin__sample-tools__")) {
                context.emit("tool.called", Map.of(
                        "tool", toolName,
                        "payload", payloadJson == null ? "" : payloadJson));
            }
            return null;
        });
    }
}
