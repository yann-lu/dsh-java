package cn.xiaofuge.deepseek.harness.api.stream;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Agent 流式对话契约（api 层）。
 *
 * <p>trigger 依赖本接口，SSE 的帧格式、心跳与合批等协议细节留在
 * {@code trigger.service.stream} 的实现里。</p>
 */
public interface IAgentStreamApi {

    /** 建立 SSE 连接，异步推送本轮对话的增量与终态。 */
    SseEmitter sendMessageStreaming(AgentMessageRequestDTO request);
}
