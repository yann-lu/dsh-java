package cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm;

import cn.xiaofuge.deepseek.harness.domain.llm.adapter.LlmAdapter;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.ResolvedRetryPolicy;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;

import java.util.List;
import java.util.concurrent.Flow;

/**
 * 按协议动态路由的委托适配器。
 * <p>
 * 对 {@code ILlmRuntimePort} 暴露为某个 provider 的固定适配器；
 * 真正发起调用时读取请求携带的 {@code protocol}（来自模型设置），
 * 委托给工厂创建的协议适配器（OpenAI 兼容 / Anthropic / Ollama）。
 *
 * @author luyan
 */
public class ProtocolRoutingAdapter implements LlmAdapter {

    private final String providerId;
    private final String defaultBaseUrl;
    private final String defaultApiKey;
    private final String defaultProtocol;
    private final LlmAdapterFactory factory;

    public ProtocolRoutingAdapter(String providerId, String defaultBaseUrl, String defaultApiKey,
                                  String defaultProtocol, LlmAdapterFactory factory) {
        this.providerId = providerId;
        this.defaultBaseUrl = defaultBaseUrl;
        this.defaultApiKey = defaultApiKey;
        this.defaultProtocol = defaultProtocol;
        this.factory = factory;
    }

    @Override
    public String providerId() {
        return providerId;
    }

    @Override
    public LlmProviderInfo providerInfo(String provider) {
        return new LlmProviderInfo(provider, provider);
    }

    @Override
    public Flow.Publisher<StreamChunk> stream(GenerateOptions options) {
        return delegate(options).stream(fillDefaults(options));
    }

    @Override
    public List<LlmModelInfo> listModels(String provider) {
        return List.of();
    }

    @Override
    public LlmResolvedModelInfo resolveModel(String provider, String model) {
        return delegate(null).resolveModel(provider, model);
    }

    @Override
    public ResolvedRetryPolicy retryPolicy(String provider) {
        return null;
    }

    private LlmAdapter delegate(GenerateOptions options) {
        String protocol = options != null && options.protocol() != null && !options.protocol().isBlank()
                ? options.protocol()
                : defaultProtocol;
        return factory.createForProtocol(providerId, protocol);
    }

    private GenerateOptions fillDefaults(GenerateOptions options) {
        String baseUrl = options.baseUrl() != null && !options.baseUrl().isBlank()
                ? options.baseUrl() : defaultBaseUrl;
        String apiKey = options.apiKey() != null && !options.apiKey().isBlank()
                ? options.apiKey() : defaultApiKey;
        String protocol = options.protocol() != null && !options.protocol().isBlank()
                ? options.protocol() : defaultProtocol;
        return new GenerateOptions(
                options.provider(), options.model(), options.reasoningEffort(),
                options.messages(), options.system(), options.tools(),
                options.temperature(), options.maxTokens(), options.stop(),
                options.sessionId(), options.purpose(), baseUrl, apiKey, protocol
        );
    }
}
