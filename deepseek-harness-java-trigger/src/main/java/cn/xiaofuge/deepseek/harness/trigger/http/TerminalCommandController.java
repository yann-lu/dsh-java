package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.TerminalOpenRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.TerminalSendRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.TerminalSendResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.TerminalSessionResponseDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.terminal.ITerminalCommandService;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSendResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSessionSnapshotVO;
import cn.xiaofuge.deepseek.harness.trigger.service.workspace.WorkspaceRegistryService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 终端命令接口（第 11 站）：打开 / 发送 / 关闭。
 * <p>显式 cwd 必须位于已注册工作区内（{@link WorkspaceRegistryService#validateCwd} 校验）。</p>
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/terminal")
public class TerminalCommandController {

    private final ITerminalCommandService terminalCommandService;
    private final WorkspaceRegistryService workspaceRegistryService;

    public TerminalCommandController(ITerminalCommandService terminalCommandService,
                                     WorkspaceRegistryService workspaceRegistryService) {
        this.terminalCommandService = terminalCommandService;
        this.workspaceRegistryService = workspaceRegistryService;
    }

    @PostMapping("/sessions")
    public Response<TerminalSessionResponseDTO> open(@RequestBody TerminalOpenRequestDTO request) {
        try {
            if (request == null) {
                throw new IllegalArgumentException("terminal open request must not be null");
            }
            String validatedCwd = workspaceRegistryService.validateCwd(request.cwd());
            TerminalSessionSnapshotVO snapshot = terminalCommandService.open(request.name(), validatedCwd);
            return Response.success(toDTO(snapshot));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        } catch (Exception e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/sessions/{sessionId}/send")
    public Response<TerminalSendResponseDTO> send(@PathVariable("sessionId") String sessionId,
                                                  @RequestBody TerminalSendRequestDTO request) {
        try {
            if (request == null) {
                throw new IllegalArgumentException("terminal send request must not be null");
            }
            long timeoutMs = request.timeoutMs() == null ? 120_000L : request.timeoutMs();
            TerminalSendResultVO result = terminalCommandService.send(sessionId, request.command(), timeoutMs);
            return Response.success(new TerminalSendResponseDTO(
                    result.sessionId(),
                    result.command(),
                    result.output(),
                    result.completed(),
                    result.truncated(),
                    result.status().name(),
                    result.exitCode(),
                    result.durationMs(),
                    result.completedAt()));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/sessions/{sessionId}/close")
    public Response<TerminalSessionResponseDTO> close(@PathVariable("sessionId") String sessionId) {
        try {
            return Response.success(toDTO(terminalCommandService.close(sessionId)));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    public static TerminalSessionResponseDTO toDTO(TerminalSessionSnapshotVO snapshot) {
        return new TerminalSessionResponseDTO(
                snapshot.sessionId(),
                snapshot.name(),
                snapshot.cwd(),
                snapshot.status().name(),
                snapshot.createdAt(),
                snapshot.updatedAt(),
                snapshot.exitCode(),
                snapshot.lastMessage(),
                snapshot.outputChars());
    }
}
