package cn.xiaofuge.deepseek.harness.cases.config;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import io.micrometer.common.util.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 渠道配置 → 请求模板。
 *
 * <p>把 {@code @Value} 集中在这一个类里，是为了让管线节点保持「零 Spring 注解」。
 * 节点只接收一个已经拼好的 {@link GenerateOptions}，它不知道 baseUrl 从哪来、
 * 也不关心 provider 是配置的还是请求指定的——那属于部署与路由，不属于流程编排。</p>
 *
 * <p><b>为什么是「模板」而不是「请求」</b>：真正的请求每步都要重填 messages 和 tools
 * （ReAct 循环里这两样每步都变）。模板只固定那些一轮之内不变的部分：渠道、模型、鉴权、采样参数。
 * 第 04 站把这个职责散在 {@code AgentUseCase.buildOptions} 里，现在抽出来，
 * 第 09 站做模型路由时只需要改这一个类。</p>
 *
 * @author luyan
 */
@Component
public class LlmRequestTemplateProvider {

    /**
     * 渠道参数。
     *
     * <p>字段带默认值是刻意的：{@code @Value} 只在 Spring 容器里生效，而
     * {@link #forTest} 手工 new 出来的实例不会被注入。给默认值后，
     * 「容器注入」和「手工 new + 赋值」两条路都不会踩 NPE——这是让单测
     * 和生产走同一段代码的前提。</p>
     */
    @Value("${harness.llm.deepseek.default-provider:deepseek}")
    private String defaultProvider = "deepseek";

    @Value("${harness.llm.deepseek.base-url:http://127.0.0.1:3425/v1}")
    private String baseUrl = "http://127.0.0.1:3425/v1";

    @Value("${harness.llm.deepseek.api-key:}")
    private String apiKey = "";

    @Value("${harness.llm.deepseek.default-model:deepseek-v4.1-flash}")
    private String defaultModel = "deepseek-v4.1-flash";

    /** 测试用构造：不经过 Spring，直接给定渠道参数。 */
    public static LlmRequestTemplateProvider forTest(String baseUrl, String apiKey, String model) {
        LlmRequestTemplateProvider provider = new LlmRequestTemplateProvider();
        provider.baseUrl = baseUrl;
        provider.apiKey = apiKey;
        provider.defaultModel = model;
        return provider;
    }

    /** 默认输出上限；请求里带 maxTokens 时以请求为准。 */
    private static final int DEFAULT_MAX_TOKENS = 8192;

    /**
     * 不带用户请求的默认模板：给「压缩摘要」这类系统内部请求用。
     *
     * <p>它们没有 AgentMessageRequestDTO，也不该受请求里的 maxTokens/渠道覆盖影响。</p>
     */
    public GenerateOptions defaultTemplate() {
        return new GenerateOptions(
                defaultProvider,
                defaultModel,
                "medium",
                List.<Message>of(),
                "",
                null,
                0.3,
                2000,
                null,
                "",
                "system",
                baseUrl,
                apiKey);
    }

    /**
     * 造一个请求模板。
     *
     * <p>{@code messages} 与 {@code tools} 故意留空/占位：它们由循环每步重建。
     * 传进去也只会被 {@code withStep} 覆盖，写进去反而误导读者以为有用。</p>
     */
    public GenerateOptions templateFor(AgentMessageRequestDTO request, String sessionId) {
        String provider = StringUtils.isNotBlank(request.channelCode())
                ? request.channelCode()
                : defaultProvider;
        return new GenerateOptions(
                provider,
                defaultModel,
                StringUtils.isNotBlank(request.reasoningEffort()) ? request.reasoningEffort() : "medium",
                List.<Message>of(),
                "",                                   // system：由 SystemPromptAssembler 每轮装配
                null,                                 // tools：由循环按 registry 每步重建
                1.0,
                request.maxTokens() != null ? request.maxTokens() : DEFAULT_MAX_TOKENS,
                null,
                sessionId,
                "",
                baseUrl,
                apiKey);
    }
}
