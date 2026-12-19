package cn.xiaofuge.deepseek.harness.domain.agent.service.subagent;

import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.AgentModelSettingResolver;

/**
 * 进程内 Fork 子 Agent：与 Spawn 共享隔离运行逻辑，但使用 Fork 身份。
 */
public class ForkInProcessProvider extends SpawnInProcessProvider {

    public ForkInProcessProvider(ILlmRuntimePort llmRuntimePort,
                                 AgentModelSettingResolver modelSettingResolver) {
        super(llmRuntimePort, modelSettingResolver);
    }

    @Override
    public String name() {
        return "fork";
    }

    @Override
    public SubagentResult execute(SubagentRequest request) {
        return runPrompt(request,
                "You are a forked subagent continuing from the parent session. Solve the requested subtask and return a concise result.");
    }
}
