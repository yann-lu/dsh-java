package cn.xiaofuge.deepseek.harness.domain.schedule.service;

import cn.xiaofuge.deepseek.harness.domain.schedule.adapter.repository.IScheduleRepository;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.entity.ScheduleRecord;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.valobj.ScheduleKind;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.valobj.ScheduleState;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.valobj.ScheduleView;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScheduleServiceTest {

    @Test
    void createsListsDeletesAndDrivesDueReminders() {
        InMemoryScheduleRepository repo = new InMemoryScheduleRepository();
        ScheduleService service = new ScheduleService(repo);

        ScheduleRecord after = service.createAfter("s-1", "喝水", Duration.ofSeconds(60));
        ScheduleRecord every = service.createEvery("s-1", "站会", Duration.ofSeconds(300));
        ScheduleRecord other = service.createAfter("s-2", "别人的", Duration.ofSeconds(60));

        List<ScheduleView> views = service.list("s-1");
        assertEquals(2, views.size());
        assertTrue(views.stream().allMatch(v -> v.state() == ScheduleState.SCHEDULED));

        assertFalse(service.delete("s-1", other.id()), "不能删除别的会话的提醒");
        assertTrue(service.delete("s-1", after.id()));
        assertEquals(1, service.list("s-1").size());

        Instant future = Instant.now().plusSeconds(1000);
        List<ScheduleRecord> due = service.drive("s-1", future);
        assertEquals(1, due.size());
        assertEquals(every.id(), due.get(0).id());
        ScheduleRecord advanced = repo.findById(every.id()).orElseThrow();
        assertEquals(ScheduleKind.EVERY, advanced.kind());
        assertTrue(advanced.scheduledAt().isAfter(future));

        assertThrows(IllegalArgumentException.class,
                () -> service.createAfter("s-1", "x", Duration.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> service.createAt("s-1", "x", Instant.now().minusSeconds(1)));
    }

    private static final class InMemoryScheduleRepository implements IScheduleRepository {
        private final Map<String, ScheduleRecord> store = new ConcurrentHashMap<>();

        @Override public void save(ScheduleRecord record) { store.put(record.id(), record); }

        @Override public void deleteById(String id) { store.remove(id); }

        @Override public Optional<ScheduleRecord> findById(String id) { return Optional.ofNullable(store.get(id)); }

        @Override
        public List<ScheduleRecord> findBySessionId(String sessionId) {
            return new ArrayList<>(store.values().stream()
                    .filter(r -> r.sessionId().equals(sessionId)).toList());
        }

        @Override
        public List<ScheduleRecord> findDue(String sessionId, Instant now) {
            return new ArrayList<>(store.values().stream()
                    .filter(r -> r.sessionId().equals(sessionId) && !r.scheduledAt().isAfter(now))
                    .toList());
        }
    }
}
