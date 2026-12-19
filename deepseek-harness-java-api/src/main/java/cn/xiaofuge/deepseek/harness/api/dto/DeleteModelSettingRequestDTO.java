package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 删除模型设置请求。
 *
 * @param channelCode 模型渠道编码（必填）
 *
 * @author luyan
 */
public record DeleteModelSettingRequestDTO(
        String channelCode
) {
}
