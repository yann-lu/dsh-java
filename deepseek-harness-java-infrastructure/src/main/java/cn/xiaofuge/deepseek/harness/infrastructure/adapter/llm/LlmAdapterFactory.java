package cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm;

import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.AuthScheme;
import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelPreset;
import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelPresets;
import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelProtocol;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.LlmAdapter;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm.anthropic.AnthropicAdapter;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm.deepseek.DeepSeekAdapterOptions;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm.openai.OpenAiCompatibleAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * LLM 适配器工厂。
 * <p>
 * 按渠道协议为任意 provider 动态创建适配器：新增渠道只需要在模型设置里写
 * providerCode + protocol，不必为每个厂商注册新 Bean。
 *
 * @author luyan
 */
@Component
public class LlmAdapterFactory {

    private static final int DEFAULT_MAX_TOKENS = 8_192;
    private static final int DEFAULT_CONTEXT_WINDOW = 128_000;
    private static final int STREAM_IDLE_TIMEOUT_MS = 300_000;

    private final ObjectMapper objectMapper;

    public LlmAdapterFactory(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 为指定 provider 创建按协议路由的委托适配器。
     */
    public LlmAdapter create(String provider) {
        ChannelPreset preset = ChannelPresets.findById(provider).orElse(null);
        String defaultBaseUrl = preset != null ? preset.baseUrl() : "";
        String defaultApiKey = preset != null && preset.authScheme() == AuthScheme.NONE ? "ollama" : "";
        String defaultProtocol = preset != null ? preset.protocol().code() : ChannelProtocol.OPENAI.code();
        return new ProtocolRoutingAdapter(provider, defaultBaseUrl, defaultApiKey, defaultProtocol, this);
    }

    /**
     * 按协议编码创建实际的协议适配器。
     */
    LlmAdapter createForProtocol(String provider, String protocol) {
        ChannelProtocol resolved = ChannelProtocol.fromCode(protocol);
        return switch (resolved) {
            case ANTHROPIC -> new AnthropicAdapter(provider, objectMapper);
            case OPENAI, OLLAMA -> {
                DeepSeekAdapterOptions options = new DeepSeekAdapterOptions(
                        defaultBaseUrlOf(provider),
                        defaultApiKeyOf(provider),
                        DEFAULT_MAX_TOKENS,
                        DEFAULT_CONTEXT_WINDOW,
                        STREAM_IDLE_TIMEOUT_MS,
                        List.of(),
                        null);
                yield new OpenAiCompatibleAdapter(provider, options, objectMapper);
            }
        };
    }

    private static String defaultBaseUrlOf(String provider) {
        return ChannelPresets.findById(provider).map(ChannelPreset::baseUrl).orElse("");
    }

    private static String defaultApiKeyOf(String provider) {
        return ChannelPresets.findById(provider)
                .map(p -> p.authScheme() == AuthScheme.NONE ? "ollama" : "")
                .orElse("");
    }
}
