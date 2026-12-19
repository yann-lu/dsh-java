package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 保存模型设置请求。
 *
 * @param channelCode 渠道编码（主键；编辑时回传原值）
 * @param displayName 用户可见的渠道名称；为空时取 channelCode
 * @param providerCode 供应商标识（如 deepseek / qwen / custom）
 * @param modelCode 模型编码
 * @param baseUrl API 基础地址（可空，走模板/文件兜底）
 * @param apiKeyRef 凭据引用（可空，本地渠道无需鉴权）
 * @param protocol 渠道协议编码（openai / anthropic / ollama），空值按 openai 处理
 * @param enabled 是否启用
 *
 * @author luyan
 */
public record SaveModelSettingRequestDTO(
        String channelCode,
        String displayName,
        String providerCode,
        String modelCode,
        String baseUrl,
        String apiKeyRef,
        String protocol,
        boolean enabled
) {
}
