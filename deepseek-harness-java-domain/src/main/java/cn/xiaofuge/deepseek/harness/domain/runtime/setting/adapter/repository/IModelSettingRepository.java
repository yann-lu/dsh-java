package cn.xiaofuge.deepseek.harness.domain.runtime.setting.adapter.repository;

import cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.entity.ModelSettingEntity;

import java.util.List;
import java.util.Optional;

/**
 * 模型设置仓储接口。
 *
 * @author luyan
 */
public interface IModelSettingRepository {

    /** 保存模型设置（同一 channelCode 覆盖）。 */
    void save(ModelSettingEntity setting);

    /** 查询全部模型设置。 */
    List<ModelSettingEntity> queryAll();

    /** 按渠道编码查询模型设置。 */
    Optional<ModelSettingEntity> findByChannelCode(String channelCode);

    /** 查询当前激活的模型渠道。 */
    Optional<ModelSettingEntity> findActive();

    /** 将指定渠道置为当前生效项（其他渠道取消激活）。 */
    boolean activate(String channelCode);

    /** 删除指定模型渠道。 */
    void deleteByChannelCode(String channelCode);
}
