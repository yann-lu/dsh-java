package cn.xiaofuge.deepseek.harness.infrastructure.adapter.jobs;

import cn.xiaofuge.deepseek.harness.domain.jobs.adapter.repository.IJobRegistryRepository;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.entity.JobRecord;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版后台任务仓储（本地单用户模式；重启即丢）。
 *
 * @author luyan
 */
public class InMemoryJobRegistryRepository implements IJobRegistryRepository {

    private final Map<String, JobRecord> store = new ConcurrentHashMap<>();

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
            if (sessionId != null && sessionId.equals(record.ownerSessionId())) {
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
