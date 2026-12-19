package cn.xiaofuge.deepseek.harness.cases.runtime;

import cn.xiaofuge.deepseek.harness.api.dto.ActivateModelSettingRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.ChannelPresetResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.ModelSettingResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.SaveModelSettingRequestDTO;
import cn.xiaofuge.deepseek.harness.domain.channel.IChannelPresetQueryService;
import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelPresetVO;
import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelProtocol;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.IModelSettingCommandService;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.IModelSettingQueryService;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.valobj.ModelSettingVO;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 模型设置用例：HTTP DTO ↔ 领域 VO 翻译与入口校验。
 * <p>规则都在 {@code ModelSettingService}；这里只做协议层与领域层的隔离。</p>
 *
 * @author luyan
 */
@Service
public class ModelSettingUseCase {

    private final IModelSettingQueryService queryService;
    private final IModelSettingCommandService commandService;
    private final IChannelPresetQueryService presetQueryService;

    public ModelSettingUseCase(IModelSettingQueryService queryService,
                               IModelSettingCommandService commandService,
                               IChannelPresetQueryService presetQueryService) {
        this.queryService = queryService;
        this.commandService = commandService;
        this.presetQueryService = presetQueryService;
    }

    public List<ModelSettingResponseDTO> listSettings() {
        return queryService.queryAll().stream().map(ModelSettingUseCase::toDTO).toList();
    }

    public ModelSettingResponseDTO save(SaveModelSettingRequestDTO request) {
        if (request == null) {
            throw new IllegalArgumentException("保存请求不能为空");
        }
        if (request.channelCode() == null || request.channelCode().isBlank()) {
            throw new IllegalArgumentException("channelCode 不能为空");
        }
        String displayName = request.displayName() == null || request.displayName().isBlank()
                ? request.channelCode().trim()
                : request.displayName().trim();
        String protocol = ChannelProtocol.fromCode(request.protocol()).code();
        ModelSettingVO saved = commandService.save(
                request.channelCode().trim(),
                displayName,
                request.providerCode(),
                request.modelCode(),
                request.baseUrl(),
                request.apiKeyRef(),
                protocol,
                request.enabled());
        return toDTO(saved);
    }

    public void delete(String channelCode) {
        if (channelCode == null || channelCode.isBlank()) {
            throw new IllegalArgumentException("channelCode 不能为空");
        }
        commandService.deleteByChannelCode(channelCode.trim());
    }

    public ModelSettingResponseDTO activate(ActivateModelSettingRequestDTO request) {
        if (request == null || request.channelCode() == null || request.channelCode().isBlank()) {
            throw new IllegalArgumentException("channelCode 不能为空");
        }
        return toDTO(commandService.activate(request.channelCode().trim()));
    }

    public List<ChannelPresetResponseDTO> listPresets() {
        return presetQueryService.listPresets().stream().map(ModelSettingUseCase::toDTO).toList();
    }

    private static ModelSettingResponseDTO toDTO(ModelSettingVO vo) {
        return new ModelSettingResponseDTO(
                vo.channelCode(),
                vo.displayName(),
                vo.providerCode(),
                vo.modelCode(),
                vo.baseUrl(),
                vo.apiKeyRef(),
                vo.protocol(),
                vo.enabled(),
                vo.active(),
                vo.updatedAt()
        );
    }

    private static ChannelPresetResponseDTO toDTO(ChannelPresetVO vo) {
        return new ChannelPresetResponseDTO(
                vo.id(),
                vo.displayName(),
                vo.protocol(),
                vo.baseUrl(),
                vo.authScheme(),
                vo.modelSuggestions(),
                vo.regionGroup()
        );
    }
}
