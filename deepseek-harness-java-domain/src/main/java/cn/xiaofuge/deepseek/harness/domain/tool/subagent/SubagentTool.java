package cn.xiaofuge.deepseek.harness.domain.tool.subagent;

import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SubagentRegistry;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SubagentRequest;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SubagentResult;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;

import java.util.List;
import java.util.Map;

/**
 * subagent 工具：把子 Agent 当成一个工具调用。
 */
public class SubagentTool implements ToolDefinition {

    private final SubagentRegistry registry;

    public SubagentTool(SubagentRegistry registry) {
        this.registry = registry;
    }

    @Override
    public String name() {
        return "subagent";
    }

    @Override
    public String description() {
        return "Delegate a subtask to a subagent provider (spawn/fork/claude-code/codex/acp). Returns a truncated result.";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of(
                        "prompt", Map.of("type", "string", "description", "交给子 Agent 的任务"),
                        "provider", Map.of("type", "string", "description", "子 Agent 提供方，默认 spawn"),
                        "cwd", Map.of("type", "string", "description", "可选工作目录"),
                        "timeout_seconds", Map.of("type", "integer", "description", "可选超时秒数")),
                "required", List.of("prompt"));
    }

    @Override
    @SuppressWarnings("unchecked")
    public ToolExecutionResult execute(Map<String, Object> args) {
        Map<String, Object> argMap = args == null ? Map.of() : args;
        Object promptValue = argMap.get("prompt");
        String prompt = promptValue == null ? "" : String.valueOf(promptValue).trim();
        if (prompt.isEmpty()) {
            return ToolExecutionResult.fail("prompt 必填", "MISSING_PARAM");
        }
        String provider = argMap.get("provider") == null ? null : String.valueOf(argMap.get("provider")).trim();
        String cwd = argMap.get("cwd") == null ? null : String.valueOf(argMap.get("cwd")).trim();
        Integer timeout = argMap.get("timeout_seconds") instanceof Number n ? n.intValue() : null;
        SubagentResult result = registry.run(new SubagentRequest(provider, prompt, cwd, timeout));
        if (!result.success()) {
            return ToolExecutionResult.fail("子 Agent 失败[" + result.provider() + "]: " + result.error(), "SUBAGENT_FAILED");
        }
        return ToolExecutionResult.ok("[" + result.provider() + " · " + result.durationMs() + "ms]\n" + result.output());
    }
}
