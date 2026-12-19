package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.GoalViewResponseDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.goal.IGoalQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 目标查询接口（第 12 站）。
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/goals")
public class GoalQueryController {

    private final IGoalQueryService goalQueryService;

    public GoalQueryController(IGoalQueryService goalQueryService) {
        this.goalQueryService = goalQueryService;
    }

    @GetMapping
    public Response<List<GoalViewResponseDTO>> listGoals() {
        try {
            return Response.success(goalQueryService.listGoals().stream()
                    .map(GoalCommandController::toView).toList());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @GetMapping("/{sessionId}")
    public Response<GoalViewResponseDTO> getGoal(@PathVariable("sessionId") String sessionId) {
        try {
            return Response.success(goalQueryService.getGoal(sessionId)
                    .map(GoalCommandController::toView)
                    .orElseGet(() -> GoalViewResponseDTO.empty(sessionId)));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }
}
