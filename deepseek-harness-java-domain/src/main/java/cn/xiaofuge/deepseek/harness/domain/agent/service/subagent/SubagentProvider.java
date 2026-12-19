package cn.xiaofuge.deepseek.harness.domain.agent.service.subagent;

/**
 * 子 Agent 提供方 SPI。
 */
public interface SubagentProvider {

    String name();

    default boolean available() {
        return true;
    }

    SubagentResult execute(SubagentRequest request);
}
