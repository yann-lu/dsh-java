package cn.xiaofuge.deepseek.harness.domain.jobs.service;

import cn.xiaofuge.deepseek.harness.domain.jobs.IJobRegistryService;
import cn.xiaofuge.deepseek.harness.domain.jobs.adapter.repository.IJobRegistryRepository;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.entity.JobRecord;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.entity.JobStart;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobOutcome;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobSnapshot;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 进程内后台任务注册表：启动任务、异步执行、状态查询与取消。
 * <p>
 * 任务在独立线程池里运行；取消时同时中断执行线程（shell 执行器收到中断会强杀进程）。
 * 仓储用内存实现，进程重启即丢——本地单用户阶段够用，生产需要换持久化实现。
 *
 * @author luyan
 */
public class JobRegistryService implements IJobRegistryService {

    private static final Logger log = LoggerFactory.getLogger(JobRegistryService.class);

    private final IJobRegistryRepository repository;
    private final ExecutorService executor;
    private final Map<String, Future<?>> runningFutures = new ConcurrentHashMap<>();
    private final Map<String, JobRecord> runningRecords = new ConcurrentHashMap<>();
    private final AtomicInteger idCounter = new AtomicInteger(0);
    private volatile boolean closed;

    public JobRegistryService(IJobRegistryRepository repository) {
        this.repository = repository;
        this.executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "harness-job");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Override
    public JobSnapshot start(JobStart start) {
        if (closed) {
            throw new IllegalStateException("Job 注册表已关闭");
        }
        if (start == null || start.work() == null) {
            throw new IllegalArgumentException("job start 不能为空");
        }
        String id = "job-" + idCounter.incrementAndGet();
        JobRecord record = new JobRecord(id, start.kind(), start.label(), start.ownerSessionId());
        repository.save(record);
        runningRecords.put(id, record);

        Future<?> future = executor.submit(() -> {
            try {
                JobOutcome outcome = start.work().call();
                record.complete(outcome != null
                        ? outcome
                        : new JobOutcome(JobStatus.FAILED, "empty job outcome", null));
            } catch (CancellationException e) {
                record.complete(new JobOutcome(JobStatus.KILLED, "cancelled", null));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                record.complete(new JobOutcome(JobStatus.KILLED, "interrupted", null));
            } catch (Exception e) {
                String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                record.complete(new JobOutcome(JobStatus.FAILED, message, null));
            } finally {
                repository.save(record);
                runningFutures.remove(id);
                runningRecords.remove(id);
                log.debug("[Job] {} finished status={}", id, record.status());
            }
        });
        runningFutures.put(id, future);
        if (record.status() != JobStatus.RUNNING) {
            runningFutures.remove(id);
            runningRecords.remove(id);
        }
        return JobSnapshot.from(record);
    }

    @Override
    public Optional<JobSnapshot> read(String id, String requestingSessionId) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return repository.findById(id)
                .filter(record -> ownedBy(record, requestingSessionId))
                .map(JobSnapshot::from);
    }

    @Override
    public List<JobSnapshot> list(String requestingSessionId) {
        List<JobRecord> records = requestingSessionId == null || requestingSessionId.isBlank()
                ? repository.findAll()
                : repository.findByOwnerSessionId(requestingSessionId);
        return records.stream()
                .sorted(Comparator.comparing(JobRecord::startedAt).reversed())
                .map(JobSnapshot::from)
                .toList();
    }

    @Override
    public boolean cancel(String id, String requestingSessionId, String reason) {
        if (id == null || id.isBlank()) {
            return false;
        }
        Optional<JobRecord> found = repository.findById(id)
                .filter(record -> ownedBy(record, requestingSessionId));
        if (found.isEmpty()) {
            return false;
        }
        JobRecord record = found.get();
        if (record.status() != JobStatus.RUNNING) {
            return false;
        }
        record.complete(new JobOutcome(JobStatus.KILLED,
                reason == null || reason.isBlank() ? "cancelled" : reason,
                record.output()));
        Future<?> future = runningFutures.remove(id);
        if (future != null) {
            future.cancel(true);
        }
        repository.save(record);
        return true;
    }

    /** 关闭注册表：取消所有仍在运行的任务并停掉线程池。 */
    public void close() {
        closed = true;
        for (String id : List.copyOf(runningRecords.keySet())) {
            cancel(id, null, "registry closed");
        }
        executor.shutdownNow();
    }

    private static boolean ownedBy(JobRecord record, String requestingSessionId) {
        if (requestingSessionId == null || requestingSessionId.isBlank()) {
            return true;
        }
        return requestingSessionId.equals(record.ownerSessionId());
    }
}
