package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.ActivatePluginRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.InstallPluginRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.InstalledPluginResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.PluginInventoryItemDTO;
import cn.xiaofuge.deepseek.harness.api.dto.PluginLifecycleResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.RunPluginRequestDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.plugin.IPluginRegistryService;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.entity.HarnessPluginEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * 插件安装与生命周期接口（第 13 站）。
 *
 * <pre>
 * POST /api/harness/plugins/install
 * POST /api/harness/plugins/activate
 * POST /api/harness/plugins/run
 * POST /api/harness/plugins/{id}/disable|enable|uninstall|reload
 * GET  /api/harness/plugins
 * GET  /api/harness/plugins/inventory
 * GET  /api/harness/plugins/{id}/status
 * </pre>
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/plugins")
public class HarnessPluginController {

    private final IPluginRegistryService pluginRegistryService;

    public HarnessPluginController(IPluginRegistryService pluginRegistryService) {
        this.pluginRegistryService = pluginRegistryService;
    }

    @PostMapping("/install")
    public Response<InstalledPluginResponseDTO> install(@RequestBody InstallPluginRequestDTO request) {
        try {
            if (request == null) {
                throw new IllegalArgumentException("请求不能为空");
            }
            HarnessPluginEntity entity = pluginRegistryService.install(
                    request.pluginId(), request.displayName(), request.pluginVersion(),
                    request.runtimeType(), request.sourcePath(), request.entrypoint());
            return Response.success(toInstalled(entity));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/activate")
    public Response<PluginLifecycleResponseDTO> activate(@RequestBody ActivatePluginRequestDTO request) {
        try {
            if (request == null) {
                throw new IllegalArgumentException("请求不能为空");
            }
            return Response.success(lifecycle(pluginRegistryService.activate(request.pluginId()), "activated"));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (IllegalStateException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/run")
    public Response<PluginLifecycleResponseDTO> run(@RequestBody RunPluginRequestDTO request) {
        try {
            if (request == null) {
                throw new IllegalArgumentException("请求不能为空");
            }
            String message = pluginRegistryService.run(request.pluginId());
            HarnessPluginEntity entity = pluginRegistryService.status(request.pluginId())
                    .orElseThrow(() -> new IllegalArgumentException("插件未安装: " + request.pluginId()));
            return Response.success(new PluginLifecycleResponseDTO(
                    entity.pluginId(), entity.status().name(), message, Instant.now()));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (IllegalStateException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/{pluginId}/disable")
    public Response<PluginLifecycleResponseDTO> disable(@PathVariable("pluginId") String pluginId) {
        return lifecycleCall(() -> lifecycle(pluginRegistryService.disable(pluginId), "disabled"));
    }

    @PostMapping("/{pluginId}/enable")
    public Response<PluginLifecycleResponseDTO> enable(@PathVariable("pluginId") String pluginId) {
        return lifecycleCall(() -> lifecycle(pluginRegistryService.enable(pluginId), "enabled"));
    }

    @PostMapping("/{pluginId}/uninstall")
    public Response<PluginLifecycleResponseDTO> uninstall(@PathVariable("pluginId") String pluginId) {
        return lifecycleCall(() -> lifecycle(pluginRegistryService.uninstall(pluginId), "uninstalled"));
    }

    @PostMapping("/{pluginId}/reload")
    public Response<PluginLifecycleResponseDTO> reload(@PathVariable("pluginId") String pluginId) {
        return lifecycleCall(() -> lifecycle(pluginRegistryService.activate(pluginId), "reloaded"));
    }

    @GetMapping
    public Response<List<InstalledPluginResponseDTO>> list() {
        try {
            return Response.success(pluginRegistryService.list().stream().map(this::toInstalled).toList());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @GetMapping("/inventory")
    public Response<List<PluginInventoryItemDTO>> inventory() {
        try {
            List<PluginInventoryItemDTO> items = pluginRegistryService.list().stream()
                    .map(entity -> new PluginInventoryItemDTO(
                            entity.pluginId(), entity.displayName(), entity.pluginVersion(),
                            entity.runtimeType().name(), entity.installMode(), entity.status().name(),
                            entity.sourcePath(), entity.entrypoint(),
                            pluginRegistryService.toolsOf(entity.pluginId())))
                    .toList();
            return Response.success(items);
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @GetMapping("/{pluginId}/status")
    public Response<PluginLifecycleResponseDTO> status(@PathVariable("pluginId") String pluginId) {
        try {
            HarnessPluginEntity entity = pluginRegistryService.status(pluginId)
                    .orElseThrow(() -> new IllegalArgumentException("插件未安装: " + pluginId));
            String tools = pluginRegistryService.toolsOf(pluginId).toString();
            return Response.success(new PluginLifecycleResponseDTO(
                    entity.pluginId(), entity.status().name(), "tools=" + tools, entity.installedAt()));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @FunctionalInterface
    private interface Action {
        PluginLifecycleResponseDTO run();
    }

    private Response<PluginLifecycleResponseDTO> lifecycleCall(Action action) {
        try {
            return Response.success(action.run());
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (IllegalStateException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    private PluginLifecycleResponseDTO lifecycle(HarnessPluginEntity entity, String message) {
        String tools = "UNINSTALLED".equals(entity.status().name())
                ? "[]"
                : pluginRegistryService.toolsOf(entity.pluginId()).toString();
        return new PluginLifecycleResponseDTO(entity.pluginId(), entity.status().name(),
                message + " tools=" + tools, Instant.now());
    }

    private InstalledPluginResponseDTO toInstalled(HarnessPluginEntity entity) {
        return new InstalledPluginResponseDTO(
                entity.pluginId(), entity.displayName(), entity.pluginVersion(),
                entity.runtimeType().name(), entity.installMode(), entity.status().name(),
                entity.sourcePath(), entity.entrypoint(), entity.installedAt());
    }
}
