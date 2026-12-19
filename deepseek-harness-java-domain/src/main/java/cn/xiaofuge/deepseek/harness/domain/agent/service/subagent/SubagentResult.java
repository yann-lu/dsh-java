package cn.xiaofuge.deepseek.harness.domain.agent.service.subagent;

/**
 * 子 Agent 执行结果（输出已截断）。
 */
public record SubagentResult(
        String provider,
        String output,
        boolean success,
        String error,
        long durationMs
) {
}
