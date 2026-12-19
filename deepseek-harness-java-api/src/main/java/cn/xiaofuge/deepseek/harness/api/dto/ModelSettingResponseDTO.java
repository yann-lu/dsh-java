package cn.xiaofuge.deepseek.harness.api.dto;

import java.time.Instant;

/**
 * 返回一条用户可见的模型设置记录。
 *
 * @param channelCode 模型渠道编码
 * @param displayName 用户可见的渠道名称
 * @param providerCode 供应商标识
 * @param modelCode 模型编码
 * @param baseUrl API 基础地址
 * @param apiKeyRef API Key 引用
 * @param protocol 渠道协议编码（openai / anthropic / ollama）
 * @param enabled 是否启用
 * @param active 是否为当前生效的模型渠道
 * @param updatedAt 更新时间
 *
 * @author luyan
 */
public record ModelSettingResponseDTO(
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
}
