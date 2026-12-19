package cn.xiaofuge.deepseek.harness.cases.config;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.IModelSettingQueryService;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.AgentModelSettingResolver;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * 渠道解析结果 → 模型请求模板。
 *
 * <p>把「渠道选择」与「请求参数拼装」集中在这里，管线节点保持零 Spring 注解。
 * 第 10 站起模板不再直接读 {@code harness.yml}：先经 {@link AgentModelSettingResolver}
 * 走「请求显式 channelCode → 数据库 active 渠道 → 文件兜底」三级解析，
 * 再产出带 provider / model / baseUrl / apiKey / protocol 的 {@link GenerateOptions}。</p>
 *
 * @author luyan
 */
@Component
public class LlmRequestTemplateProvider {

    private static final int DEFAULT_MAX_TOKENS = 8192;
    private static final int SYSTEM_MAX_TOKENS = 2000;

    private final AgentModelSettingResolver modelSettingResolver;

    public LlmRequestTemplateProvider(AgentModelSettingResolver modelSettingResolver) {
        this.modelSettingResolver = modelSettingResolver;
    }

    /**
     * 测试用构造：不经过 Spring，不连数据库（渠道查询恒为空，直接走文件兜底参数）。
     */
    public static LlmRequestTemplateProvider forTest(String baseUrl, String apiKey, String model) {
        IModelSettingQueryService empty = new IModelSettingQueryService() {
            @Override
            public List<cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.valobj.ModelSettingVO> queryAll() {
                return List.of();
            }

            @Override
            public Optional<cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.valobj.ModelSettingVO>
                    findByChannelCode(String channelCode) {
                return Optional.empty();
            }

            @Override
            public Optional<cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.valobj.ModelSettingVO>
                    findActive() {
                return Optional.empty();
            }
        };
        AgentModelSettingResolver resolver = new AgentModelSettingResolver(
                empty, "default", "deepseek", model, baseUrl, apiKey);
        return new LlmRequestTemplateProvider(resolver);
    }

    /**
     * 不带用户请求的默认模板：给压缩摘要、意图分类这类系统内部请求用。
     */
    public GenerateOptions defaultTemplate() {
        AgentOptions options = modelSettingResolver.resolve(null, null);
        return new GenerateOptions(
                options.provider(),
                options.model(),
                "medium",
                List.<Message>of(),
                "",
                null,
                0.3,
                SYSTEM_MAX_TOKENS,
                null,
                "",
                "system",
                options.baseUrl(),
                options.apiKey(),
                options.protocol());
    }

    /**
     * 造一个请求模板：{@code messages} 与 {@code tools} 留空，由 ReAct 循环每步重建。
     */
    public GenerateOptions templateFor(AgentMessageRequestDTO request, String sessionId) {
        AgentOptions resolved = modelSettingResolver
                .resolve(request.channelCode(), request.maxTokens())
                .withReasoningEffort(request.reasoningEffort());
        String effort = resolved.reasoningEffort() != null && !resolved.reasoningEffort().isBlank()
                ? resolved.reasoningEffort()
                : "medium";
        int maxTokens = resolved.maxTokens() != null ? resolved.maxTokens() : DEFAULT_MAX_TOKENS;
        return new GenerateOptions(
                resolved.provider(),
                resolved.model(),
                effort,
                List.<Message>of(),
                "",
                null,
                1.0,
                maxTokens,
                null,
                sessionId,
                "",
                resolved.baseUrl(),
                resolved.apiKey(),
                resolved.protocol());
    }
}
