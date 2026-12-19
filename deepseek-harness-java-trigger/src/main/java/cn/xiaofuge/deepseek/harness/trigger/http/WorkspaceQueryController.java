package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.WorkspaceEntryResponseDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.trigger.service.workspace.WorkspaceRegistryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 工作区查询接口（第 11 站）。
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/agent")
public class WorkspaceQueryController {

    private final WorkspaceRegistryService workspaceRegistryService;

    public WorkspaceQueryController(WorkspaceRegistryService workspaceRegistryService) {
        this.workspaceRegistryService = workspaceRegistryService;
    }

    @GetMapping("/workspaces")
    public Response<List<WorkspaceEntryResponseDTO>> getWorkspaces() {
        try {
            return Response.success(workspaceRegistryService.listWorkspaces());
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (Exception e) {
            return Response.internalError(e.getMessage());
        }
    }

    @GetMapping("/workspaces/list")
    public Response<List<String>> listDirectories(
            @RequestParam(value = "path", required = false) String path) {
        try {
            return Response.success(workspaceRegistryService.listDirectories(path));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (Exception e) {
            return Response.internalError(e.getMessage());
        }
    }
}
