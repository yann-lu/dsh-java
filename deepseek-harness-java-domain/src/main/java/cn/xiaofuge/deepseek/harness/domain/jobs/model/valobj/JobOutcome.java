package cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj;

/**
 * 后台任务终态结果。
 *
 * @author luyan
 */
public record JobOutcome(JobStatus status, String detail, String output) {
}
