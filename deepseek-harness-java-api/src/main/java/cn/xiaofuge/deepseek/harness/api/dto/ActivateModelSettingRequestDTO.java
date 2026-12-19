package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 激活模型设置请求：将指定模型渠道切换为当前生效渠道。
 *
 * @param channelCode 模型渠道编码
 *
 * @author luyan
 */
public record ActivateModelSettingRequestDTO(
        String channelCode
) {
}
