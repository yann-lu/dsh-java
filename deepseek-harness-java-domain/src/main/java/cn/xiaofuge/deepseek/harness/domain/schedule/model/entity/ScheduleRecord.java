package cn.xiaofuge.deepseek.harness.domain.schedule.model.entity;

import cn.xiaofuge.deepseek.harness.domain.schedule.model.valobj.ScheduleKind;

import java.time.Instant;

/**
 * 调度记录（会话内提醒；当前实现仅内存仓储、无后台调度线程）。
 *
 * @author luyan
 */
public record ScheduleRecord(
        String id,
        ScheduleKind kind,
        String prompt,
        Long afterSeconds,
        Long everySeconds,
        Instant scheduledAt,
        String sessionId
) {
    public ScheduleRecord {
        if (prompt == null || prompt.isBlank()) {
            throw new IllegalArgumentException("prompt must not be blank");
        }
    }
}
