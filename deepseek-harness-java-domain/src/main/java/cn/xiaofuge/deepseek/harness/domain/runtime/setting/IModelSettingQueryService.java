package cn.xiaofuge.deepseek.harness.domain.runtime.setting;

import cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.valobj.ModelSettingVO;

import java.util.List;
import java.util.Optional;

/**
 * 模型设置查询服务接口。
 *
 * @author luyan
 */
public interface IModelSettingQueryService {

    /** 查询全部模型设置。 */
    List<ModelSettingVO> queryAll();

    /** 按渠道编码查询模型设置。 */
    Optional<ModelSettingVO> findByChannelCode(String channelCode);

    /** 查询当前激活的模型渠道。 */
    Optional<ModelSettingVO> findActive();
}
