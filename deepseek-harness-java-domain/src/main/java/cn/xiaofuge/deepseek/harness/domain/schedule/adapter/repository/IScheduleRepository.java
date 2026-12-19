package cn.xiaofuge.deepseek.harness.domain.schedule.adapter.repository;

import cn.xiaofuge.deepseek.harness.domain.schedule.model.entity.ScheduleRecord;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 调度记录仓储契约。
 *
 * @author luyan
 */
public interface IScheduleRepository {

    void save(ScheduleRecord record);

    void deleteById(String id);

    Optional<ScheduleRecord> findById(String id);

    List<ScheduleRecord> findBySessionId(String sessionId);

    List<ScheduleRecord> findDue(String sessionId, Instant now);
}
