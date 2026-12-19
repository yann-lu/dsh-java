package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentRunRegistry;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 控制台收尾接口：取消正在运行的 Agent 回合（停止按钮）。
 */
@RestController
@RequestMapping("/api/agent")
public class AgentCancelController {

    private final AgentRunRegistry registry;

    public AgentCancelController(AgentRunRegistry registry) {
        this.registry = registry;
    }

    @PostMapping("/{agentId}/cancel")
    public Response<Map<String, Object>> cancel(@PathVariable("agentId") String agentId) {
        try {
            boolean cancelled = registry.cancel(agentId);
            return Response.success(Map.of("agentId", agentId, "cancelled", cancelled));
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }
}
