package cn.xiaofuge.deepseek.harness.domain.agent.service.subagent;

import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentOptions;
import cn.xiaofuge.deepseek.harness.domain.agent.service.run.ReactLoopAgent;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.AgentModelSettingResolver;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.ToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolCallExecutor;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolLifecycleListener;

import java.util.List;
import java.util.UUID;

/**
 * 进程内 Spawn 子 Agent：独立 SessionLog 跑一轮 ReAct，输出截断后返回。
 */
public class SpawnInProcessProvider implements SubagentProvider {

    public static final int MAX_OUTPUT_CHARS = 20_000;

    protected final ILlmRuntimePort llmRuntimePort;
    protected final AgentModelSettingResolver modelSettingResolver;

    public SpawnInProcessProvider(ILlmRuntimePort llmRuntimePort,
                                  AgentModelSettingResolver modelSettingResolver) {
        this.llmRuntimePort = llmRuntimePort;
        this.modelSettingResolver = modelSettingResolver;
    }

    @Override
    public String name() {
        return "spawn";
    }

    @Override
    public SubagentResult execute(SubagentRequest request) {
        return runPrompt(request, "You are a helpful subagent. Complete the requested task concisely.");
    }

    protected SubagentResult runPrompt(SubagentRequest request, String systemPrompt) {
        long startedAt = System.currentTimeMillis();
        String prompt = request == null ? null : request.prompt();
        if (prompt == null || prompt.isBlank()) {
            return new SubagentResult(name(), "", false, "prompt 不能为空", 0);
        }
        try {
            AgentOptions options = modelSettingResolver.resolve(null, null);
            String runId = "sub_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            GenerateOptions template = new GenerateOptions(
                    options.provider(), options.model(), "medium", List.of(), systemPrompt,
                    null, 0.3, options.maxTokens(), null, runId, "subagent",
                    options.baseUrl(), options.apiKey(), options.protocol());
            SessionLog session = new SessionLog(runId);
            Message message = Message.createUser(List.of(new TextBlock(prompt)), new MessageSource.UserResources());
            ToolRegistry registry = new InMemoryToolRegistry();
            ToolCallExecutor executor = new ToolCallExecutor(registry, session, 120_000L);
            StringBuilder output = new StringBuilder();
            ReactLoopAgent.TurnResult result = new ReactLoopAgent(llmRuntimePort).run(
                    template, systemPrompt, List.of(message), session, registry, executor,
                    output::append, text -> {
                    }, ToolLifecycleListener.NOOP);
            long duration = System.currentTimeMillis() - startedAt;
            if (result.error() != null) {
                return new SubagentResult(name(), output.toString(), false, result.error(), duration);
            }
            return new SubagentResult(name(), truncate(output.toString()), true, null, duration);
        } catch (RuntimeException e) {
            return new SubagentResult(name(), "", false,
                    e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(),
                    System.currentTimeMillis() - startedAt);
        }
    }

    protected static String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= MAX_OUTPUT_CHARS
                ? text
                : text.substring(0, MAX_OUTPUT_CHARS) + "\n...(subagent 输出过长已截断)";
    }
}
