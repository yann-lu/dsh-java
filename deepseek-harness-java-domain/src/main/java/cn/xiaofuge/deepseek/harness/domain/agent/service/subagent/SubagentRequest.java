package cn.xiaofuge.deepseek.harness.domain.agent.service.subagent;

/**
 * 子 Agent 执行请求。
 */
public record SubagentRequest(
        String provider,
        String prompt,
        String cwd,
        Integer timeoutSeconds
) {
}
