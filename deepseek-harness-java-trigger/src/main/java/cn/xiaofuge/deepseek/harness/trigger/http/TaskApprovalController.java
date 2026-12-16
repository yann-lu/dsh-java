package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.TaskApprovalResponseDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.cases.task.HarnessTaskUseCase;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提交期任务审批入口：把停在 PENDING_APPROVAL 的任务放行并执行。
 *
 * <pre>
 * POST /api/harness/approvals/{sessionId}/approve
 * </pre>
 *
 * <p>和同路径下的运行期审批 {@code /{idOrSessionId}/resolve} 区分开：
 * 这里是对整条任务点头（提交期），那里是对一次工具调用点头（运行期）。</p>
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/approvals")
public class TaskApprovalController {

    private final HarnessTaskUseCase taskUseCase;

    public TaskApprovalController(HarnessTaskUseCase taskUseCase) {
        this.taskUseCase = taskUseCase;
    }

    @PostMapping("/{sessionId}/approve")
    public Response<TaskApprovalResponseDTO> approve(@PathVariable("sessionId") String sessionId) {
        try {
            return Response.success(taskUseCase.approve(sessionId));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }
}
