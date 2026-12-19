package cn.xiaofuge.deepseek.harness.domain.tool.jobs;

import cn.xiaofuge.deepseek.harness.domain.jobs.IJobRegistryService;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;

import java.util.Map;

/**
 * {@code job_kill} 工具：取消一个仍在运行的后台任务。
 *
 * @author luyan
 */
public class JobKillTool implements ToolDefinition {

    private final IJobRegistryService jobs;
    private final String sessionId;

    public JobKillTool(IJobRegistryService jobs, String sessionId) {
        this.jobs = jobs;
        this.sessionId = sessionId;
    }

    @Override
    public String name() {
        return "job_kill";
    }

    @Override
    public String description() {
        return "取消当前会话中仍在运行的后台任务。";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of(
                        "job_id", Map.of("type", "string", "description", "要取消的任务 id"),
                        "reason", Map.of("type", "string", "description", "可选取消原因")),
                "required", java.util.List.of("job_id"));
    }

    @Override
    @SuppressWarnings("unchecked")
    public ToolExecutionResult execute(Map<String, Object> args) {
        Map<String, Object> argMap = args == null ? Map.of() : args;
        String jobId = argMap.get("job_id") == null ? "" : String.valueOf(argMap.get("job_id")).trim();
        if (jobId.isEmpty()) {
            return ToolExecutionResult.fail("job_id 必填", "MISSING_PARAM");
        }
        String reason = argMap.get("reason") == null ? "" : String.valueOf(argMap.get("reason")).trim();
        try {
            boolean killed = jobs.cancel(jobId, sessionId, reason);
            if (!killed) {
                return ToolExecutionResult.fail("后台任务不在运行或不存在: " + jobId, "JOB_NOT_RUNNING");
            }
            return ToolExecutionResult.ok("已取消后台任务 " + jobId
                    + (reason.isEmpty() ? "" : "（" + reason + "）"));
        } catch (RuntimeException e) {
            return ToolExecutionResult.fail("job_kill 失败: " + e.getMessage(), "JOB_KILL_FAILED");
        }
    }
}
