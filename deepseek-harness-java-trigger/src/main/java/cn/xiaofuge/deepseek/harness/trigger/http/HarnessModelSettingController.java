package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.ActivateModelSettingRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.DiscoverModelsRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.ModelSettingResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.SaveModelSettingRequestDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.cases.runtime.ModelSettingUseCase;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm.UpstreamModelSyncService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 模型设置与上游模型发现接口（第 10 站）。
 *
 * <pre>
 * GET    /api/harness/settings/models                查询全部渠道
 * POST   /api/harness/settings/models                保存/更新渠道
 * POST   /api/harness/settings/models/active         切换激活渠道
 * DELETE /api/harness/settings/models/{channelCode}  删除渠道
 * POST   /api/harness/settings/models/discover       从上游发现模型
 * </pre>
 *
 * <p>模型发现单独直调 {@link UpstreamModelSyncService}：它只做 HTTP 出站，
 * 不属于领域规则；任何失败都只返回错误，不会改动已保存的渠道配置。</p>
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/settings/models")
public class HarnessModelSettingController {

    private final ModelSettingUseCase modelSettingUseCase;
    private final UpstreamModelSyncService upstreamModelSyncService;

    public HarnessModelSettingController(ModelSettingUseCase modelSettingUseCase,
                                         UpstreamModelSyncService upstreamModelSyncService) {
        this.modelSettingUseCase = modelSettingUseCase;
        this.upstreamModelSyncService = upstreamModelSyncService;
    }

    @GetMapping
    public Response<List<ModelSettingResponseDTO>> queryAll() {
        return Response.success(modelSettingUseCase.listSettings());
    }

    @PostMapping
    public Response<ModelSettingResponseDTO> save(@RequestBody SaveModelSettingRequestDTO request) {
        try {
            return Response.success(modelSettingUseCase.save(request));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/active")
    public Response<ModelSettingResponseDTO> activate(@RequestBody ActivateModelSettingRequestDTO request) {
        try {
            return Response.success(modelSettingUseCase.activate(request));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @DeleteMapping("/{channelCode}")
    public Response<Void> delete(@PathVariable("channelCode") String channelCode) {
        try {
            modelSettingUseCase.delete(channelCode);
            return Response.success(null);
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/discover")
    public Response<List<String>> discover(@RequestBody DiscoverModelsRequestDTO request) {
        try {
            if (request == null) {
                throw new IllegalArgumentException("发现请求不能为空");
            }
            return Response.success(upstreamModelSyncService.syncModels(
                    request.baseUrl(), request.apiKeyRef(), request.protocol()));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }
}
