package cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj;

/**
 * 后台任务状态。
 *
 * @author luyan
 */
public enum JobStatus {
    RUNNING,
    STOPPING,
    COMPLETED,
    KILLED,
    FAILED
}
