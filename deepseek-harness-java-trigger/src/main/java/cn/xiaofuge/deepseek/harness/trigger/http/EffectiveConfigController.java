package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.IModelSettingQueryService;
import cn.xiaofuge.deepseek.harness.infrastructure.config.ApprovalSettings;
import cn.xiaofuge.deepseek.harness.infrastructure.config.AuthSettings;
import cn.xiaofuge.deepseek.harness.infrastructure.config.SandboxSettings;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 生效配置只读查询（脱敏）：Key/Password/Secret/Token 一律不返回原文。
 */
@RestController
@RequestMapping("/api/harness/config")
public class EffectiveConfigController {

    private final Environment environment;
    private final IModelSettingQueryService modelSettingQueryService;
    private final AuthSettings authSettings;
    private final ApprovalSettings approvalSettings;
    private final SandboxSettings sandboxSettings;

    public EffectiveConfigController(Environment environment,
                                     IModelSettingQueryService modelSettingQueryService,
                                     AuthSettings authSettings,
                                     ApprovalSettings approvalSettings,
                                     SandboxSettings sandboxSettings) {
        this.environment = environment;
        this.modelSettingQueryService = modelSettingQueryService;
        this.authSettings = authSettings;
        this.approvalSettings = approvalSettings;
        this.sandboxSettings = sandboxSettings;
    }

    @GetMapping("/effective")
    public Response<Map<String, Object>> effective() {
        try {
            String[] profiles = environment.getActiveProfiles();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("port", environment.getProperty("server.port", "8090"));
            result.put("profiles", profiles.length == 0 ? List.of("default") : List.of(profiles));
            result.put("authEnabled", authSettings.getApiKeys().stream().anyMatch(k -> k != null && !k.isBlank()));
            result.put("authKeyCount", (int) authSettings.getApiKeys().stream().filter(k -> k != null && !k.isBlank()).count());

            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("provider", environment.getProperty("harness.llm.deepseek.default-provider", ""));
            fallback.put("model", environment.getProperty("harness.llm.deepseek.default-model", ""));
            fallback.put("baseUrl", maskUrl(environment.getProperty("harness.llm.deepseek.base-url", "")));
            fallback.put("apiKey", maskSecret(environment.getProperty("harness.llm.deepseek.api-key", "")));
            result.put("fileModelFallback", fallback);

            result.put("activeChannel", modelSettingQueryService.findActive()
                    .map(vo -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("channelCode", vo.channelCode());
                        item.put("providerCode", vo.providerCode());
                        item.put("modelCode", vo.modelCode());
                        item.put("protocol", vo.protocol());
                        item.put("baseUrl", maskUrl(vo.baseUrl()));
                        item.put("apiKeyRef", maskSecret(vo.apiKeyRef()));
                        item.put("enabled", vo.enabled());
                        return (Object) item;
                    })
                    .orElse(Map.of("note", "数据库无激活渠道，使用文件配置兜底")));

            Map<String, Object> sandbox = new LinkedHashMap<>();
            sandbox.put("defaultMode", sandboxSettings.defaultMode());
            sandbox.put("shellEnabled", sandboxSettings.shellEnabled());
            sandbox.put("fsEnabled", sandboxSettings.fsEnabled());
            result.put("sandbox", sandbox);

            result.put("approvalRequiredTools", approvalSettings.requiredTools());
            result.put("approvalRuntimeTimeoutMs", approvalSettings.runtimeTimeoutMs());
            result.put("workspaceRoot", environment.getProperty("harness.workspace.root", "./workspaces"));
            result.put("extensionsConfigFile", environment.getProperty(
                    "harness.extensions.file", "${user.home}/.dsh/extensions.json"));
            return Response.success(result);
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    private static String maskSecret(String value) {
        return value == null || value.isBlank() ? "" : "***";
    }

    private static String maskUrl(String value) {
        if (value == null || value.isBlank()) {
            return value == null ? "" : value;
        }
        return value.replaceAll("//([^/@]+@)", "//***@");
    }
}
