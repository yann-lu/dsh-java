package cn.xiaofuge.deepseek.harness.domain.tool.jobs;

import cn.xiaofuge.deepseek.harness.domain.jobs.IJobRegistryService;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobSnapshot;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;

import java.util.List;
import java.util.Map;

/**
 * {@code job_list} 工具：列出当前会话的后台任务。
 *
 * @author luyan
 */
public class JobListTool implements ToolDefinition {

    private final IJobRegistryService jobs;
    private final String sessionId;

    public JobListTool(IJobRegistryService jobs, String sessionId) {
        this.jobs = jobs;
        this.sessionId = sessionId;
    }

    @Override
    public String name() {
        return "job_list";
    }

    @Override
    public String description() {
        return "列出当前会话的后台任务（运行中、已完成、失败、已取消）。";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of("type", "object", "additionalProperties", false, "properties", Map.of());
    }

    @Override
    public ToolExecutionResult execute(Map<String, Object> args) {
        List<JobSnapshot> list = jobs.list(sessionId);
        if (list.isEmpty()) {
            return ToolExecutionResult.ok("当前会话没有后台任务。");
        }
        StringBuilder sb = new StringBuilder();
        for (JobSnapshot job : list) {
            sb.append("- ").append(job.id()).append(" [").append(job.status()).append("] ")
                    .append(job.label() == null ? "" : job.label());
            if (job.detail() != null) {
                sb.append(" (").append(job.detail()).append(")");
            }
            sb.append('\n');
        }
        return ToolExecutionResult.ok(sb.toString().trim());
    }
}
