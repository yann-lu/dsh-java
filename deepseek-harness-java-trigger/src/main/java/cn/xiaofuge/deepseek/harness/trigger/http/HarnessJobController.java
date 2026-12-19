package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.jobs.IJobRegistryService;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobSnapshot;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 后台任务查询与控制接口（第 11 站，供控制台面板使用）。
 * <p>Agent 侧仍通过 job_run / job_list / job_output / job_kill 工具操作任务。</p>
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/jobs")
public class HarnessJobController {

    private final IJobRegistryService jobRegistryService;

    public HarnessJobController(IJobRegistryService jobRegistryService) {
        this.jobRegistryService = jobRegistryService;
    }

    @GetMapping
    public Response<List<JobSnapshot>> list(@RequestParam(value = "sessionId", required = false) String sessionId) {
        try {
            return Response.success(jobRegistryService.list(sessionId));
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @GetMapping("/{id}")
    public Response<JobSnapshot> read(@PathVariable("id") String id,
                                      @RequestParam(value = "sessionId", required = false) String sessionId) {
        try {
            return jobRegistryService.read(id, sessionId)
                    .map(Response::success)
                    .orElseGet(() -> Response.invalidArgument("后台任务不存在: " + id));
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/{id}/kill")
    public Response<Map<String, Object>> kill(@PathVariable("id") String id,
                                              @RequestParam(value = "sessionId", required = false) String sessionId,
                                              @RequestParam(value = "reason", required = false) String reason) {
        try {
            boolean killed = jobRegistryService.cancel(id, sessionId, reason);
            if (!killed) {
                return Response.invalidArgument("后台任务不在运行或不存在: " + id);
            }
            return Response.success(Map.of("jobId", id, "killed", true));
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }
}
