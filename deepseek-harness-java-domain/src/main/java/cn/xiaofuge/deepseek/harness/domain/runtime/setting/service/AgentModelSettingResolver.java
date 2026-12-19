package cn.xiaofuge.deepseek.harness.domain.runtime.setting.service;

import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentOptions;
import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelProtocol;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.IModelSettingQueryService;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.valobj.ModelSettingVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 解析 Agent 运行模型渠道：请求显式 channelCode 优先，其次数据库全局激活渠道，
 * 最后回退到文件配置兜底。
 *
 * @author luyan
 */
public class AgentModelSettingResolver {

    private static final Logger log = LoggerFactory.getLogger(AgentModelSettingResolver.class);
    private static final int DEFAULT_MAX_TOKENS = 8192;

    private final IModelSettingQueryService queryService;
    private final String fallbackChannel;
    private final String fallbackProvider;
    private final String fallbackModel;
    private final String fallbackBaseUrl;
    private final String fallbackApiKey;

    public AgentModelSettingResolver(IModelSettingQueryService queryService,
                                     String fallbackChannel,
                                     String fallbackProvider,
                                     String fallbackModel,
                                     String fallbackBaseUrl,
                                     String fallbackApiKey) {
        this.queryService = queryService;
        this.fallbackChannel = fallbackChannel;
        this.fallbackProvider = fallbackProvider;
        this.fallbackModel = fallbackModel;
        this.fallbackBaseUrl = fallbackBaseUrl;
        this.fallbackApiKey = fallbackApiKey;
    }

    public AgentOptions resolve(String requestedChannelCode, Integer requestedMaxTokens) {
        boolean requested = hasText(requestedChannelCode);
        ModelSettingVO setting = requested
                ? queryService.findByChannelCode(requestedChannelCode).filter(ModelSettingVO::enabled).orElse(null)
                : queryService.findActive().filter(ModelSettingVO::enabled).orElse(null);

        int maxTokens = requestedMaxTokens != null ? requestedMaxTokens : DEFAULT_MAX_TOKENS;
        if (setting == null) {
            if (requested) {
                log.warn("[ModelSetting] 请求渠道 '{}' 不存在或未启用，回退文件配置 channel={} model={}",
                        requestedChannelCode, fallbackChannel, fallbackModel);
            } else {
                log.warn("[ModelSetting] 数据库中没有启用的激活渠道，回退文件配置 channel={} model={}",
                        fallbackChannel, fallbackModel);
            }
            return new AgentOptions(
                    fallbackChannel,
                    fallbackProvider,
                    fallbackModel,
                    maxTokens,
                    null,
                    fallbackBaseUrl,
                    fallbackApiKey,
                    ChannelProtocol.OPENAI.code());
        }

        if (!hasText(setting.baseUrl()) || !hasText(setting.apiKeyRef())) {
            log.warn("[ModelSetting] 渠道 '{}' 缺少 baseUrl 或 apiKeyRef，将依赖模板/协议默认值",
                    setting.channelCode());
        }
        String protocol = ChannelProtocol.fromCode(setting.protocol()).code();
        log.info("[ModelSetting] 使用渠道 '{}' provider={} model={} protocol={}",
                setting.channelCode(), setting.providerCode(), setting.modelCode(), protocol);
        return new AgentOptions(
                setting.channelCode(),
                setting.providerCode(),
                setting.modelCode(),
                maxTokens,
                null,
                setting.baseUrl(),
                setting.apiKeyRef(),
                protocol);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
