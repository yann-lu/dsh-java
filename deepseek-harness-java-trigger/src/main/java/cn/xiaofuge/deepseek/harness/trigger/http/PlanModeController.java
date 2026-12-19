package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.PlanModeRequestDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentRun;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentRunRegistry;
import cn.xiaofuge.deepseek.harness.domain.plan.model.valobj.PlanModeState;
import cn.xiaofuge.deepseek.harness.domain.plan.service.PlanModeService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Optional;

/**
 * 计划模式接口（第 12 站）：进入/退出/查询某个 Agent 会话的计划模式状态。
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/plan")
public class PlanModeController {

    private final AgentRunRegistry registry;
    private final PlanModeService planModeService;

    public PlanModeController(AgentRunRegistry registry, PlanModeService planModeService) {
        this.registry = registry;
        this.planModeService = planModeService;
    }

    @PostMapping("/enter")
    public Response<Map<String, Object>> enter(@RequestBody PlanModeRequestDTO request) {
        try {
            AgentRun run = requireRun(request);
            planModeService.enterPlanMode(run.sessionLog());
            return Response.success(Map.of(
                    "agentId", run.agentId(), "sessionId", run.sessionId(), "mode", "PLANNING"));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/exit")
    public Response<Map<String, Object>> exit(@RequestBody PlanModeRequestDTO request) {
        try {
            AgentRun run = requireRun(request);
            String plan = request == null ? null : request.plan();
            planModeService.submitPlan(run.sessionLog(), plan);
            return Response.success(Map.of(
                    "agentId", run.agentId(), "sessionId", run.sessionId(),
                    "mode", "APPROVED", "plan", plan.trim()));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @GetMapping("/{agentId}")
    public Response<Map<String, Object>> state(@PathVariable("agentId") String agentId) {
        try {
            AgentRun run = registry.find(agentId)
                    .orElseThrow(() -> new IllegalArgumentException("Agent 会话不存在: " + agentId));
            PlanModeState state = planModeService.foldState(run.sessionLog());
            return Response.success(Map.of(
                    "agentId", run.agentId(), "sessionId", run.sessionId(), "mode", stateName(state)));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    private AgentRun requireRun(PlanModeRequestDTO request) {
        if (request == null) {
            throw new IllegalArgumentException("请求不能为空");
        }
        Optional<AgentRun> run = request.agentId() != null && !request.agentId().isBlank()
                ? registry.find(request.agentId())
                : registry.findBySessionId(request.sessionId());
        return run.orElseThrow(() -> new IllegalArgumentException("Agent 会话不存在，请先发送一条消息"));
    }

    private static String stateName(PlanModeState state) {
        if (state instanceof PlanModeState.Planning) {
            return "PLANNING";
        }
        if (state instanceof PlanModeState.Approved) {
            return "APPROVED";
        }
        return "OFF";
    }
}
