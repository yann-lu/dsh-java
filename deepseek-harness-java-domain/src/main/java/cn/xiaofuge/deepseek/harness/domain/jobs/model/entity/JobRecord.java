package cn.xiaofuge.deepseek.harness.domain.jobs.model.entity;

import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobKind;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobOutcome;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobStatus;

import java.time.Instant;

/**
 * 一条后台任务的运行记录。
 * <p>状态迁移由 {@link #complete(JobOutcome)} 收口，并且幂等：
 * 只有仍处于 RUNNING 的任务才接受终态写入，避免「取消后工作线程又完成」把 KILLED 覆盖回 COMPLETED。</p>
 *
 * @author luyan
 */
public class JobRecord {

    private final String id;
    private final JobKind kind;
    private final String label;
    private final String ownerSessionId;
    private final Instant startedAt = Instant.now();

    private volatile JobStatus status;
    private volatile String detail;
    private volatile String output;
    private volatile Instant finishedAt;
    private volatile JobOutcome outcome;

    public JobRecord(String id, JobKind kind, String label, String ownerSessionId) {
        this.id = id;
        this.kind = kind;
        this.label = label;
        this.ownerSessionId = ownerSessionId;
        this.status = JobStatus.RUNNING;
    }

    /** 写入终态；已经结束的任务不再被改写。 */
    public synchronized void complete(JobOutcome result) {
        if (status != JobStatus.RUNNING) {
            return;
        }
        this.outcome = result;
        this.status = result.status();
        this.detail = result.detail();
        this.output = result.output();
        this.finishedAt = Instant.now();
    }

    public String id() { return id; }
    public JobKind kind() { return kind; }
    public String label() { return label; }
    public String ownerSessionId() { return ownerSessionId; }
    public JobStatus status() { return status; }
    public String detail() { return detail; }
    public String output() { return output; }
    public JobOutcome outcome() { return outcome; }
    public Instant startedAt() { return startedAt; }
    public Instant finishedAt() { return finishedAt; }
}
