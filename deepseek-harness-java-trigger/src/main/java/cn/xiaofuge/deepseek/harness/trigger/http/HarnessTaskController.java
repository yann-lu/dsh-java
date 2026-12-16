package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.PendingTaskApprovalDTO;
import cn.xiaofuge.deepseek.harness.api.dto.SubmitTaskRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.TaskSubmitResponseDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.cases.task.HarnessTaskUseCase;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 任务提交与待审批列表（第 08 站）。
 *
 * <pre>
 * POST /api/harness/tasks/submit   → 提交任务：免审批直接执行到 COMPLETED/FAILED；
 *                                    需审批停在 PENDING_APPROVAL
 * GET  /api/harness/tasks/pending  → 提交期审批的待办列表
 * </pre>
 *
 * <p>为什么待审批列表放在 {@code /tasks/pending} 而不是原版的 {@code /api/harness/approvals/pending}：
 * 那个路径在第 06 站已经是<b>运行期审批</b>的待办接口了。两个审批面必须分开看——
 * 一个是「任务要不要放行」，一个是「这一句工具调用要不要放行」。</p>
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/tasks")
public class HarnessTaskController {

    private final HarnessTaskUseCase taskUseCase;

    public HarnessTaskController(HarnessTaskUseCase taskUseCase) {
        this.taskUseCase = taskUseCase;
    }

    @PostMapping("/submit")
    public Response<TaskSubmitResponseDTO> submit(@RequestBody SubmitTaskRequestDTO request) {
        try {
            return Response.success(taskUseCase.submit(request));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @GetMapping("/pending")
    public Response<List<PendingTaskApprovalDTO>> pending(
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return Response.success(taskUseCase.pending(limit));
    }
}
