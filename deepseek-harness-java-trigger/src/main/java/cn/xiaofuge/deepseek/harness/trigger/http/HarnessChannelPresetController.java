package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.ChannelPresetResponseDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.cases.runtime.ModelSettingUseCase;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 渠道模板查询接口：返回内置模板供控制台快捷填充。
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/channels")
public class HarnessChannelPresetController {

    private final ModelSettingUseCase modelSettingUseCase;

    public HarnessChannelPresetController(ModelSettingUseCase modelSettingUseCase) {
        this.modelSettingUseCase = modelSettingUseCase;
    }

    @GetMapping("/presets")
    public Response<List<ChannelPresetResponseDTO>> listPresets() {
        return Response.success(modelSettingUseCase.listPresets());
    }
}
