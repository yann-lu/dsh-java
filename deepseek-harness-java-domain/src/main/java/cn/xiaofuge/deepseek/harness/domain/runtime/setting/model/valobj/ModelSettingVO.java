package cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.valobj;

import java.time.Instant;

/**
 * 模型设置视图对象。
 *
 * @param channelCode  模型渠道编码
 * @param displayName  用户可见的渠道名称
 * @param providerCode 提供方编码
 * @param modelCode    模型编码
 * @param baseUrl      提供方基础地址
 * @param apiKeyRef    API Key 引用
 * @param protocol     渠道协议编码（openai / anthropic / ollama），空值按 openai 处理
 * @param enabled      是否启用
 * @param active       是否为当前生效的模型渠道
 * @param updatedAt    更新时间
 *
 * @author luyan
 */
public record ModelSettingVO(
        String channelCode,
        String displayName,
        String providerCode,
        String modelCode,
        String baseUrl,
        String apiKeyRef,
        String protocol,
        boolean enabled,
        boolean active,
        Instant updatedAt
) {
    public ModelSettingVO(String channelCode, String displayName, String providerCode, String modelCode,
                          String baseUrl, String apiKeyRef, String protocol,
                          boolean enabled, Instant updatedAt) {
        this(channelCode, displayName, providerCode, modelCode, baseUrl, apiKeyRef, protocol,
                enabled, false, updatedAt);
    }
}
