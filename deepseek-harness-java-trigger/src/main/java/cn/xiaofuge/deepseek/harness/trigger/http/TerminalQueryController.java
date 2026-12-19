package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.TerminalReadResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.TerminalSessionResponseDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.terminal.ITerminalQueryService;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalReadResultVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 终端查询接口（第 11 站）：会话列表与输出读取。
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/terminal")
public class TerminalQueryController {

    private final ITerminalQueryService terminalQueryService;

    public TerminalQueryController(ITerminalQueryService terminalQueryService) {
        this.terminalQueryService = terminalQueryService;
    }

    @GetMapping("/sessions")
    public Response<List<TerminalSessionResponseDTO>> listSessions() {
        try {
            return Response.success(terminalQueryService.list().stream()
                    .map(TerminalCommandController::toDTO)
                    .toList());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @GetMapping("/sessions/{sessionId}/read")
    public Response<TerminalReadResponseDTO> read(
            @PathVariable("sessionId") String sessionId,
            @RequestParam(name = "maxChars", defaultValue = "8000") int maxChars) {
        try {
            TerminalReadResultVO result = terminalQueryService.read(sessionId, maxChars);
            return Response.success(new TerminalReadResponseDTO(
                    result.sessionId(),
                    result.content(),
                    result.truncated(),
                    result.status().name(),
                    result.exitCode()));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }
}
