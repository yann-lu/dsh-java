package cn.xiaofuge.deepseek.harness.domain.schedule.model.valobj;

import cn.xiaofuge.deepseek.harness.domain.schedule.model.entity.ScheduleRecord;

import java.time.Instant;

/**
 * 调度视图。
 *
 * @author luyan
 */
public record ScheduleView(ScheduleRecord record, ScheduleState state, String deliveryMode) {

    public static ScheduleView of(ScheduleRecord record, Instant now) {
        ScheduleState state = record.scheduledAt().isAfter(now)
                ? ScheduleState.SCHEDULED
                : ScheduleState.OVERDUE;
        return new ScheduleView(record, state, "session-local");
    }
}
