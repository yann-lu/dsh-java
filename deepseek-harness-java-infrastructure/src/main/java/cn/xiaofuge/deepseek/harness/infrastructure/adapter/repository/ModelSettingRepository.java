package cn.xiaofuge.deepseek.harness.infrastructure.adapter.repository;

import cn.xiaofuge.deepseek.harness.domain.runtime.setting.adapter.repository.IModelSettingRepository;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.entity.ModelSettingEntity;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.IHarnessModelSettingDao;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.po.HarnessModelSettingPO;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 模型设置 JDBC 仓储（MyBatis 注解 DAO）。
 * <p>
 * 「全局只有一个 active」靠事务里的两步完成：先清空所有 active，再置位目标行。
 * 保存一条 active 记录时同理，避免出现两条同时生效的渠道。
 *
 * @author luyan
 */
@Repository
public class ModelSettingRepository implements IModelSettingRepository {

    private final IHarnessModelSettingDao dao;

    public ModelSettingRepository(IHarnessModelSettingDao dao) {
        this.dao = dao;
    }

    @Override
    @Transactional
    public void save(ModelSettingEntity setting) {
        if (setting.isActive()) {
            dao.clearActive();
        }
        dao.save(new HarnessModelSettingPO(
                setting.getChannelCode(),
                setting.getDisplayName(),
                setting.getProviderCode(),
                setting.getModelCode(),
                setting.getBaseUrl(),
                setting.getApiKeyRef(),
                setting.getProtocol(),
                setting.isEnabled(),
                setting.isActive(),
                setting.getUpdatedAt()
        ));
    }

    @Override
    public List<ModelSettingEntity> queryAll() {
        return dao.queryAll().stream().map(ModelSettingRepository::toEntity).toList();
    }

    @Override
    public Optional<ModelSettingEntity> findByChannelCode(String channelCode) {
        return dao.findByChannelCode(channelCode).map(ModelSettingRepository::toEntity);
    }

    @Override
    public Optional<ModelSettingEntity> findActive() {
        return dao.findActive().map(ModelSettingRepository::toEntity);
    }

    @Override
    @Transactional
    public boolean activate(String channelCode) {
        dao.clearActive();
        return dao.activate(channelCode, Instant.now()) > 0;
    }

    @Override
    @Transactional
    public void deleteByChannelCode(String channelCode) {
        dao.deleteByChannelCode(channelCode);
    }

    private static ModelSettingEntity toEntity(HarnessModelSettingPO po) {
        return new ModelSettingEntity(
                po.channelCode(),
                po.displayName(),
                po.providerCode(),
                po.modelCode(),
                po.baseUrl(),
                po.apiKeyRef(),
                po.protocol(),
                po.enabled(),
                po.active(),
                po.updatedAt()
        );
    }
}
