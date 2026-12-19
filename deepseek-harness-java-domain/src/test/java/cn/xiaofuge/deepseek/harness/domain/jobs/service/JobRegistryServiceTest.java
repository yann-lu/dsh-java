package cn.xiaofuge.deepseek.harness.domain.jobs.service;

import cn.xiaofuge.deepseek.harness.domain.jobs.adapter.repository.IJobRegistryRepository;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.entity.JobRecord;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.entity.JobStart;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobKind;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobOutcome;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobSnapshot;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobStatus;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobRegistryServiceTest {

    @Test
    void startsJobAsynchronouslyAndCapturesOutcome() throws Exception {
        InMemoryRepository repository = new InMemoryRepository();
        JobRegistryService service = new JobRegistryService(repository);
        try {
            CountDownLatch release = new CountDownLatch(1);
            JobSnapshot started = service.start(new JobStart(JobKind.BASH, "sleep test", "s-1", () -> {
                release.await(5, TimeUnit.SECONDS);
                return new JobOutcome(JobStatus.COMPLETED, "exitCode=0", "done-output");
            }));

            assertEquals(JobStatus.RUNNING, started.status());
            assertFalse(service.read(started.id(), "s-2").isPresent(),
                    "别的会话不应看到该任务");

            release.countDown();
            JobSnapshot finished = awaitStatus(service, started.id(), "s-1", JobStatus.COMPLETED);
            assertEquals("done-output", finished.output());
            assertEquals("exitCode=0", finished.detail());
        } finally {
            service.close();
        }
    }

    @Test
    void cancelMarksRunningJobKilledAndOnlyOwnerCanCancel() throws Exception {
        InMemoryRepository repository = new InMemoryRepository();
        JobRegistryService service = new JobRegistryService(repository);
        try {
            CountDownLatch never = new CountDownLatch(1);
            JobSnapshot started = service.start(new JobStart(JobKind.BASH, "long running", "s-1", () -> {
                never.await(10, TimeUnit.SECONDS);
                return new JobOutcome(JobStatus.COMPLETED, "exitCode=0", "late");
            }));

            assertFalse(service.cancel(started.id(), "s-2", "wrong owner"));
            assertTrue(service.cancel(started.id(), "s-1", "user cancelled"));

            JobSnapshot killed = service.read(started.id(), "s-1").orElseThrow();
            assertEquals(JobStatus.KILLED, killed.status());
            assertEquals("user cancelled", killed.detail());
            assertFalse(service.cancel(started.id(), "s-1", "again"),
                    "已结束的任务不能再次取消");
        } finally {
            service.close();
        }
    }

    @Test
    void listReturnsAllJobsWhenSessionIdIsBlank() throws Exception {
        InMemoryRepository repository = new InMemoryRepository();
        JobRegistryService service = new JobRegistryService(repository);
        try {
            service.start(new JobStart(JobKind.BASH, "a", "s-1",
                    () -> new JobOutcome(JobStatus.COMPLETED, "ok", "a")));
            service.start(new JobStart(JobKind.BASH, "b", "s-2",
                    () -> new JobOutcome(JobStatus.COMPLETED, "ok", "b")));

            awaitStatus(service, "job-1", "s-1", JobStatus.COMPLETED);
            awaitStatus(service, "job-2", "s-2", JobStatus.COMPLETED);

            assertEquals(2, service.list(null).size());
            assertEquals(1, service.list("s-1").size());
        } finally {
            service.close();
        }
    }

    private JobSnapshot awaitStatus(JobRegistryService service, String id, String sessionId, JobStatus expected)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            Optional<JobSnapshot> current = service.read(id, sessionId);
            if (current.isPresent() && current.get().status() == expected) {
                return current.get();
            }
            Thread.sleep(20);
        }
        throw new AssertionError("job " + id + " did not reach " + expected);
    }

    private static final class InMemoryRepository implements IJobRegistryRepository {

        private final ConcurrentHashMap<String, JobRecord> store = new ConcurrentHashMap<>();

        @Override
        public void save(JobRecord record) {
            store.put(record.id(), record);
        }

        @Override
        public Optional<JobRecord> findById(String id) {
            return Optional.ofNullable(store.get(id));
        }

        @Override
        public List<JobRecord> findByOwnerSessionId(String sessionId) {
            List<JobRecord> result = new ArrayList<>();
            for (JobRecord record : store.values()) {
                if (sessionId.equals(record.ownerSessionId())) {
                    result.add(record);
                }
            }
            return result;
        }

        @Override
        public List<JobRecord> findAll() {
            return new ArrayList<>(store.values());
        }

        @Override
        public void deleteById(String id) {
            store.remove(id);
        }
    }
}
