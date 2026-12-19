package cn.xiaofuge.deepseek.harness.domain.schedule.service;

import cn.xiaofuge.deepseek.harness.domain.schedule.IScheduleService;
import cn.xiaofuge.deepseek.harness.domain.schedule.adapter.repository.IScheduleRepository;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.entity.ScheduleRecord;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.valobj.ScheduleKind;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.valobj.ScheduleView;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 会话级提醒服务（当前实现边界：无 @Scheduled/Quartz 调用方，仓储为内存实现，重启即丢）。
 *
 * @author luyan
 */
public class ScheduleService implements IScheduleService {

    private final IScheduleRepository repository;

    public ScheduleService(IScheduleRepository repository) {
        this.repository = repository;
    }

    @Override
    public ScheduleRecord createAfter(String sessionId, String prompt, Duration delay) {
        validateSession(sessionId);
        if (delay == null || delay.isZero() || delay.isNegative()) {
            throw new IllegalArgumentException("after delay must be positive");
        }
        ScheduleRecord record = new ScheduleRecord(
                allocateId(), ScheduleKind.AFTER, requirePrompt(prompt), delay.getSeconds(), null,
                Instant.now().plus(delay), sessionId);
        repository.save(record);
        return record;
    }

    @Override
    public ScheduleRecord createAt(String sessionId, String prompt, Instant target) {
        validateSession(sessionId);
        if (target == null || !target.isAfter(Instant.now())) {
            throw new IllegalArgumentException("at target must be in the future");
        }
        ScheduleRecord record = new ScheduleRecord(
                allocateId(), ScheduleKind.AT, requirePrompt(prompt), null, null, target, sessionId);
        repository.save(record);
        return record;
    }

    @Override
    public ScheduleRecord createEvery(String sessionId, String prompt, Duration interval) {
        validateSession(sessionId);
        if (interval == null || interval.isZero() || interval.isNegative()) {
            throw new IllegalArgumentException("every interval must be positive");
        }
        ScheduleRecord record = new ScheduleRecord(
                allocateId(), ScheduleKind.EVERY, requirePrompt(prompt), null, interval.getSeconds(),
                Instant.now().plus(interval), sessionId);
        repository.save(record);
        return record;
    }

    @Override
    public List<ScheduleView> list(String sessionId) {
        validateSession(sessionId);
        Instant now = Instant.now();
        List<ScheduleView> result = new ArrayList<>();
        for (ScheduleRecord record : repository.findBySessionId(sessionId)) {
            result.add(ScheduleView.of(record, now));
        }
        return result;
    }

    @Override
    public boolean delete(String sessionId, String id) {
        validateSession(sessionId);
        if (id == null || id.isBlank()) {
            return false;
        }
        return repository.findById(id)
                .filter(record -> sessionId.equals(record.sessionId()))
                .map(record -> {
                    repository.deleteById(id);
                    return true;
                })
                .orElse(false);
    }

    @Override
    public List<ScheduleRecord> drive(String sessionId, Instant now) {
        validateSession(sessionId);
        Instant at = now == null ? Instant.now() : now;
        List<ScheduleRecord> due = repository.findDue(sessionId, at);
        for (ScheduleRecord record : due) {
            if (record.kind() == ScheduleKind.EVERY && record.everySeconds() != null) {
                Instant next = record.scheduledAt();
                long interval = record.everySeconds();
                while (!next.isAfter(at)) {
                    next = next.plusSeconds(interval);
                }
                repository.save(new ScheduleRecord(
                        record.id(), record.kind(), record.prompt(),
                        record.afterSeconds(), record.everySeconds(), next, record.sessionId()));
            } else {
                repository.deleteById(record.id());
            }
        }
        return due;
    }

    private static void validateSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be blank");
        }
    }

    private static String requirePrompt(String prompt) {
        if (prompt == null || prompt.isBlank()) {
            throw new IllegalArgumentException("prompt must not be blank");
        }
        return prompt.trim();
    }

    private static String allocateId() {
        return "sch_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
