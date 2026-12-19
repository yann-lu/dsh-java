package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.McpConfigureRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.SkillInstallRequestDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.tool.mcp.McpServerConfig;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.extension.ExtensionManagementService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 扩展管理接口（第 14 站）：MCP 配置/卸载、技能列表与安装/删除、整体清单。
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/extensions")
public class HarnessExtensionController {

    private final ExtensionManagementService extensionManagementService;

    public HarnessExtensionController(ExtensionManagementService extensionManagementService) {
        this.extensionManagementService = extensionManagementService;
    }

    @GetMapping("/inventory")
    public Response<Map<String, Object>> inventory() {
        try {
            return Response.success(extensionManagementService.inventory());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @GetMapping("/skills")
    public Response<List<Map<String, Object>>> skills() {
        try {
            return Response.success(extensionManagementService.listSkills());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/skills/install")
    public Response<Map<String, Object>> installSkill(@RequestBody SkillInstallRequestDTO request) {
        try {
            if (request == null) {
                throw new IllegalArgumentException("请求不能为空");
            }
            var skill = extensionManagementService.installSkill(request.name(), request.sourcePath());
            return Response.success(Map.of("name", skill.name(), "path", skill.path()));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @DeleteMapping("/skills/{name}")
    public Response<Map<String, Object>> deleteSkill(@PathVariable("name") String name) {
        try {
            boolean removed = extensionManagementService.deleteSkill(name);
            if (!removed) {
                return Response.invalidArgument("技能不存在: " + name);
            }
            return Response.success(Map.of("name", name, "deleted", true));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/mcp")
    public Response<Map<String, Object>> configureMcp(@RequestBody McpConfigureRequestDTO request) {
        try {
            if (request == null) {
                throw new IllegalArgumentException("请求不能为空");
            }
            McpServerConfig config = new McpServerConfig(
                    request.name(), request.command(), request.args(), Map.of(), null,
                    request.transport(), request.url(), Map.of());
            return Response.success(extensionManagementService.configureMcp(config));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (IllegalStateException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @DeleteMapping("/mcp/{name}")
    public Response<Map<String, Object>> removeMcp(@PathVariable("name") String name) {
        try {
            boolean removed = extensionManagementService.removeMcp(name);
            if (!removed) {
                return Response.invalidArgument("MCP 服务器不存在: " + name);
            }
            return Response.success(Map.of("name", name, "removed", true));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }
}
