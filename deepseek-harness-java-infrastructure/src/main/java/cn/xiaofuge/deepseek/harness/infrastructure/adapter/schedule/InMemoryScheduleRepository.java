package cn.xiaofuge.deepseek.harness.infrastructure.adapter.schedule;

import cn.xiaofuge.deepseek.harness.domain.schedule.adapter.repository.IScheduleRepository;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.entity.ScheduleRecord;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存调度仓储（重启即丢；当前阶段用于明确「无真实调度器」的实现边界）。
 *
 * @author luyan
 */
public class InMemoryScheduleRepository implements IScheduleRepository {

    private final Map<String, ScheduleRecord> store = new ConcurrentHashMap<>();

    @Override
    public void save(ScheduleRecord record) {
        store.put(record.id(), record);
    }

    @Override
    public void deleteById(String id) {
        store.remove(id);
    }

    @Override
    public Optional<ScheduleRecord> findById(String id) {
        return Optional.ofNullable(store.get(id));
    }

    @Override
    public List<ScheduleRecord> findBySessionId(String sessionId) {
        List<ScheduleRecord> result = new ArrayList<>();
        for (ScheduleRecord record : store.values()) {
            if (sessionId != null && sessionId.equals(record.sessionId())) {
                result.add(record);
            }
        }
        return result;
    }

    @Override
    public List<ScheduleRecord> findDue(String sessionId, Instant now) {
        List<ScheduleRecord> result = new ArrayList<>();
        for (ScheduleRecord record : store.values()) {
            if (sessionId != null && sessionId.equals(record.sessionId())
                    && !record.scheduledAt().isAfter(now)) {
                result.add(record);
            }
        }
        return result;
    }
}
