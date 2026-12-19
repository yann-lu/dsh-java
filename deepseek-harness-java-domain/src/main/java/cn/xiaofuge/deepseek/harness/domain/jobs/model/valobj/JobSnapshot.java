package cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj;

import cn.xiaofuge.deepseek.harness.domain.jobs.model.entity.JobRecord;

import java.time.Instant;

/**
 * 后台任务的只读投影，可以安全交给工具和接口层。
 *
 * @author luyan
 */
public record JobSnapshot(
        String id,
        String kind,
        String label,
        String ownerSessionId,
        JobStatus status,
        String detail,
        String output,
        Instant startedAt,
        Instant finishedAt
) {
    public static JobSnapshot from(JobRecord record) {
        return new JobSnapshot(
                record.id(),
                record.kind().name().toLowerCase(),
                record.label(),
                record.ownerSessionId(),
                record.status(),
                record.detail(),
                record.output(),
                record.startedAt(),
                record.finishedAt()
        );
    }
}
