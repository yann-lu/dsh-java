package cn.xiaofuge.deepseek.harness.domain.channel;

import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelPresetVO;

import java.util.List;

/**
 * 渠道模板查询领域服务接口。
 *
 * @author luyan
 */
public interface IChannelPresetQueryService {

    /**
     * 查询全部渠道模板。
     *
     * @return 模板视图对象列表
     */
    List<ChannelPresetVO> listPresets();
}
