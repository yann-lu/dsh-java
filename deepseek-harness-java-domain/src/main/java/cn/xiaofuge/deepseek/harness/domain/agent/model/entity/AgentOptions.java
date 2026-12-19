package cn.xiaofuge.deepseek.harness.domain.agent.model.entity;

/**
 * Agent 运行时的模型渠道配置：一次请求最终解析出的渠道、模型与接入参数。
 *
 * @author luyan
 */
public record AgentOptions(
        String channelCode,
        String provider,
        String model,
        Integer maxTokens,
        String reasoningEffort,
        String baseUrl,
        String apiKey,
        String protocol
) {
    public AgentOptions {
        if (maxTokens != null && maxTokens <= 0) {
            throw new IllegalArgumentException("maxTokens must be a positive integer");
        }
    }

    public AgentOptions(String channelCode, String provider, String model, Integer maxTokens,
                        String baseUrl, String apiKey, String protocol) {
        this(channelCode, provider, model, maxTokens, null, baseUrl, apiKey, protocol);
    }

    public AgentOptions withReasoningEffort(String value) {
        if (value == null || value.isBlank()) {
            return this;
        }
        return new AgentOptions(channelCode, provider, model, maxTokens,
                value.trim().toLowerCase(), baseUrl, apiKey, protocol);
    }
}
