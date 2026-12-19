package cn.xiaofuge.deepseek.harness.domain.runtime.setting;

import cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.valobj.ModelSettingVO;

/**
 * 模型设置命令服务接口。
 *
 * @author luyan
 */
public interface IModelSettingCommandService {

    /**
     * 保存或更新模型设置（含渠道协议）。
     *
     * @param protocol 渠道协议编码（openai / anthropic / ollama），空值按 openai 兼容处理
     */
    ModelSettingVO save(String channelCode, String displayName, String providerCode, String modelCode,
                        String baseUrl, String apiKeyRef, String protocol, boolean enabled);

    /** 按渠道编码删除模型设置。 */
    void deleteByChannelCode(String channelCode);

    /**
     * 将指定模型渠道切换为当前生效渠道。
     *
     * @throws IllegalArgumentException 目标配置不存在或未启用时抛出
     */
    ModelSettingVO activate(String channelCode);
}
