package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.CreateWorkspaceRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.RenameWorkspaceRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.ReorderWorkspaceRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.WorkspaceEntryResponseDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.trigger.service.workspace.WorkspaceRegistryService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 工作区写操作接口（第 11 站）。
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/agent")
public class WorkspaceCommandController {

    private final WorkspaceRegistryService workspaceRegistryService;

    public WorkspaceCommandController(WorkspaceRegistryService workspaceRegistryService) {
        this.workspaceRegistryService = workspaceRegistryService;
    }

    @PostMapping("/workspaces")
    public Response<List<WorkspaceEntryResponseDTO>> createWorkspace(
            @RequestBody CreateWorkspaceRequestDTO request) {
        try {
            return Response.success(workspaceRegistryService.createWorkspace(request));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (Exception e) {
            return Response.internalError(e.getMessage());
        }
    }

    @DeleteMapping("/workspaces/{name}")
    public Response<List<WorkspaceEntryResponseDTO>> deleteWorkspace(@PathVariable("name") String name) {
        try {
            return Response.success(workspaceRegistryService.deleteWorkspace(name));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (Exception e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PatchMapping("/workspaces/{name}")
    public Response<List<WorkspaceEntryResponseDTO>> renameWorkspace(
            @PathVariable("name") String name,
            @RequestBody RenameWorkspaceRequestDTO request) {
        try {
            return Response.success(workspaceRegistryService.renameWorkspace(name, request));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (Exception e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PutMapping("/workspaces/order")
    public Response<List<WorkspaceEntryResponseDTO>> reorderWorkspaces(
            @RequestBody ReorderWorkspaceRequestDTO request) {
        try {
            return Response.success(workspaceRegistryService.reorderWorkspaces(request));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (Exception e) {
            return Response.internalError(e.getMessage());
        }
    }
}
