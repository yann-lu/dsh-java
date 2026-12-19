package cn.xiaofuge.deepseek.harness.domain.tool.jobs;

import cn.xiaofuge.deepseek.harness.domain.jobs.IJobRegistryService;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobSnapshot;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;

import java.util.Map;
import java.util.Optional;

/**
 * {@code job_output} 工具：读取某个后台任务的状态与输出（输出最多回填 20000 字符）。
 *
 * @author luyan
 */
public class JobOutputTool implements ToolDefinition {

    private static final int MAX_OUTPUT = 20_000;

    private final IJobRegistryService jobs;
    private final String sessionId;

    public JobOutputTool(IJobRegistryService jobs, String sessionId) {
        this.jobs = jobs;
        this.sessionId = sessionId;
    }

    @Override
    public String name() {
        return "job_output";
    }

    @Override
    public String description() {
        return "按 job_id 读取后台任务的状态与已捕获输出。";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of(
                        "job_id", Map.of("type", "string", "description", "job_run 返回的任务 id")),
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
        Optional<JobSnapshot> found = jobs.read(jobId, sessionId);
        if (found.isEmpty()) {
            return ToolExecutionResult.fail("后台任务不存在: " + jobId, "JOB_NOT_FOUND");
        }
        JobSnapshot job = found.get();
        String output = job.output() == null ? "" : job.output();
        boolean truncated = false;
        if (output.length() > MAX_OUTPUT) {
            output = output.substring(0, MAX_OUTPUT);
            truncated = true;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("job ").append(job.id()).append(" [").append(job.status()).append("]");
        if (job.detail() != null) {
            sb.append(" ").append(job.detail());
        }
        sb.append('\n').append(output);
        if (truncated) {
            sb.append("\n...(输出超过 ").append(MAX_OUTPUT).append(" 字符已截断)");
        }
        return ToolExecutionResult.ok(sb.toString());
    }
}
