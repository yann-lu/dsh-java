package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.api.stream.IAgentStreamApi;
import cn.xiaofuge.deepseek.harness.cases.agent.AgentUseCase;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Agent 对话入口（简化版）。
 *
 * <p>简化说明：原版是 Controller → AgentApi（门面接口+实现）→ IAgentUseCase（接口）→ AgentUseCase
 * 四层，其中两层纯转发。为了看清主链路，这里砍掉转发层：<b>Controller 直接调 AgentUseCase</b>。</p>
 *
 * <p>代价（也是收益）：Controller 现在除了 HTTP 绑定，还承担"异常 → 统一响应"的翻译。
 * 哪天要接 gRPC 或命令行入口，就把这里的 try/catch 复制一份——比抽象一层门面更直白。</p>
 *
 * <p>流式接口多经一层 {@link AgentStreamApi}：SSE 的帧格式、心跳、合批属于协议适配，
 * 不该塞进用例或 Controller。</p>
 */
@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private final AgentUseCase agentUseCase;
    private final IAgentStreamApi agentStreamApi;

    public AgentController(AgentUseCase agentUseCase, IAgentStreamApi agentStreamApi) {
        this.agentUseCase = agentUseCase;
        this.agentStreamApi = agentStreamApi;
    }

    /**
     * 一次性对话：等模型答完再返回（非流式）。
     */
    @PostMapping("/message")
    public Response<AgentMessageResponseDTO> sendMessage(@RequestBody AgentMessageRequestDTO request) {
        try {
            return Response.success(agentUseCase.sendMessage(request));
        } catch (IllegalArgumentException e) {          // 参数错了 → 请求方的锅
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {                   // 其它异常 → 系统的锅
            return Response.internalError(e.getMessage());
        }
    }

    /**
     * 流式对话：立即返回 SseEmitter，正文增量以 SSE 帧持续推送。
     * <p>参数错误等发生在建立连接之前，由 Spring 的统一异常处理返回普通 HTTP 响应；
     * 连接建立后的失败走 {@code error} 帧。</p>
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamMessage(@RequestBody AgentMessageRequestDTO request) {
        return agentStreamApi.sendMessageStreaming(request);
    }
}
