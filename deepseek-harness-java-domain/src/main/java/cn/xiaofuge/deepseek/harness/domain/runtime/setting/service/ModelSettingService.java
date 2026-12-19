package cn.xiaofuge.deepseek.harness.domain.runtime.setting.service;

import cn.xiaofuge.deepseek.harness.domain.runtime.setting.IModelSettingCommandService;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.IModelSettingQueryService;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.adapter.repository.IModelSettingRepository;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.entity.ModelSettingEntity;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.valobj.ModelSettingVO;

import java.util.List;
import java.util.Optional;

/**
 * 模型设置领域服务。
 * <p>
 * 维护「同一时间只有一个 enabled 渠道处于 active」这条不变量：
 * <ul>
 *   <li>保存：首个启用的渠道自动激活；更新已有渠道不会抢占当前 active；</li>
 *   <li>停用/删除 active 渠道：自动从其余启用渠道里挑一个接替；</li>
 *   <li>激活：目标必须存在且启用；存储层在同一事务里先清空再置位。</li>
 * </ul>
 *
 * @author luyan
 */
public class ModelSettingService implements IModelSettingQueryService, IModelSettingCommandService {

    private final IModelSettingRepository repository;

    public ModelSettingService(IModelSettingRepository repository) {
        this.repository = repository;
    }

    @Override
    public List<ModelSettingVO> queryAll() {
        return repository.queryAll().stream().map(ModelSettingService::toVO).toList();
    }

    @Override
    public Optional<ModelSettingVO> findByChannelCode(String channelCode) {
        return repository.findByChannelCode(channelCode).map(ModelSettingService::toVO);
    }

    @Override
    public Optional<ModelSettingVO> findActive() {
        return repository.findActive().map(ModelSettingService::toVO);
    }

    @Override
    public ModelSettingVO save(String channelCode, String displayName, String providerCode, String modelCode,
                               String baseUrl, String apiKeyRef, String protocol, boolean enabled) {
        Optional<ModelSettingEntity> existing = repository.findByChannelCode(channelCode);
        boolean hasActive = repository.queryAll().stream()
                .anyMatch(setting -> setting.isActive() && setting.isEnabled());
        boolean active = enabled && (existing.map(e -> e.isActive() || !hasActive).orElse(!hasActive));
        ModelSettingEntity entity = ModelSettingEntity.create(
                channelCode, displayName, providerCode, modelCode, baseUrl, apiKeyRef, protocol, enabled, active);
        repository.save(entity);

        boolean lostActive = existing.map(ModelSettingEntity::isActive).orElse(false) && !active;
        if (lostActive) {
            activateFirstEnabled();
        }
        return toVO(entity);
    }

    @Override
    public void deleteByChannelCode(String channelCode) {
        boolean wasActive = repository.findByChannelCode(channelCode)
                .map(ModelSettingEntity::isActive)
                .orElse(false);
        repository.deleteByChannelCode(channelCode);
        if (wasActive) {
            activateFirstEnabled();
        }
    }

    @Override
    public ModelSettingVO activate(String channelCode) {
        ModelSettingEntity target = repository.findByChannelCode(channelCode)
                .orElseThrow(() -> new IllegalArgumentException("模型渠道不存在：" + channelCode));
        if (!target.isEnabled()) {
            throw new IllegalArgumentException("模型渠道未启用，无法激活：" + channelCode);
        }
        repository.activate(channelCode);
        return repository.findByChannelCode(channelCode)
                .map(ModelSettingService::toVO)
                .orElseThrow(() -> new IllegalStateException("激活后无法读取渠道：" + channelCode));
    }

    private void activateFirstEnabled() {
        repository.queryAll().stream()
                .filter(ModelSettingEntity::isEnabled)
                .findFirst()
                .ifPresent(next -> repository.activate(next.getChannelCode()));
    }

    private static ModelSettingVO toVO(ModelSettingEntity entity) {
        return new ModelSettingVO(
                entity.getChannelCode(),
                entity.getDisplayName(),
                entity.getProviderCode(),
                entity.getModelCode(),
                entity.getBaseUrl(),
                entity.getApiKeyRef(),
                entity.getProtocol(),
                entity.isEnabled(),
                entity.isActive(),
                entity.getUpdatedAt()
        );
    }
}
