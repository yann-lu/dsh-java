package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.GoalCommandRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.GoalViewResponseDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.goal.IGoalCommandService;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalAction;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalCommandVO;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalSnapshotVO;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

/**
 * 目标命令接口（第 12 站）。
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/goals")
public class GoalCommandController {

    private final IGoalCommandService goalCommandService;

    public GoalCommandController(IGoalCommandService goalCommandService) {
        this.goalCommandService = goalCommandService;
    }

    @PostMapping("/{sessionId}")
    public Response<GoalViewResponseDTO> apply(@PathVariable("sessionId") String sessionId,
                                               @RequestBody GoalCommandRequestDTO request) {
        try {
            if (request == null || request.action() == null || request.action().isBlank()) {
                throw new IllegalArgumentException("action 不能为空");
            }
            GoalAction action = GoalAction.valueOf(request.action().trim().toUpperCase(Locale.ROOT));
            GoalSnapshotVO snapshot = goalCommandService.apply(sessionId, new GoalCommandVO(
                    action, request.goalId(), request.title(), request.description(),
                    request.blockedReason(), request.maxRounds(), request.continuationEnabled()));
            return Response.success(toView(snapshot));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (IllegalStateException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    public static GoalViewResponseDTO toView(GoalSnapshotVO snapshot) {
        return new GoalViewResponseDTO(
                snapshot.sessionId(), snapshot.goalId(), snapshot.revision(), snapshot.title(),
                snapshot.description(), snapshot.status().name(), snapshot.blockedReason(),
                snapshot.maxRounds(), snapshot.roundsStarted(), snapshot.continuationEnabled(),
                snapshot.createdAt(), snapshot.updatedAt(), true);
    }
}
