package cn.xiaofuge.deepseek.harness.domain.channel.service;

import cn.xiaofuge.deepseek.harness.domain.channel.IChannelPresetQueryService;
import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelPreset;
import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelPresetVO;
import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelPresets;

import java.util.List;

/**
 * 渠道模板查询领域服务：读取静态模板注册表并映射为视图对象。
 *
 * @author luyan
 */
public class ChannelPresetQueryService implements IChannelPresetQueryService {

    @Override
    public List<ChannelPresetVO> listPresets() {
        return ChannelPresets.all().stream()
                .map(ChannelPresetQueryService::toVO)
                .toList();
    }

    private static ChannelPresetVO toVO(ChannelPreset preset) {
        return new ChannelPresetVO(
                preset.id(),
                preset.displayName(),
                preset.protocol().code(),
                preset.baseUrl(),
                preset.authScheme().name(),
                preset.modelSuggestions(),
                preset.regionGroup()
        );
    }
}
