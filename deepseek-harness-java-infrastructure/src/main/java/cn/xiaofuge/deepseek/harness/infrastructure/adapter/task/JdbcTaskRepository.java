package cn.xiaofuge.deepseek.harness.infrastructure.adapter.task;

import cn.xiaofuge.deepseek.harness.domain.task.adapter.repository.ITaskRepository;
import cn.xiaofuge.deepseek.harness.domain.task.model.entity.HarnessTask;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.HarnessStatus;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.TaskRepositoryMapper;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.TaskRow;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.TaskSessionRow;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.TaskViewRow;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 任务持久化端口实现（MySQL / MyBatis）。
 *
 * <p><b>事务边界就落在这里</b>，而且只有两处小事务：</p>
 * <ul>
 *   <li>{@link #save}：任务行 + 会话行一起写，避免「有任务没会话」的半成品；</li>
 *   <li>{@link #transition}：状态列 + 镜像列一起改，条件 UPDATE 保证并发下只有一个人推进。</li>
 * </ul>
 * <p>耗时最长的模型执行不在任何事务里——它发生在 {@code transition(QUEUED→RUNNING)}
 * 和 {@code transition(RUNNING→COMPLETED)} 之间。</p>
 *
 * @author luyan
 */
public class JdbcTaskRepository implements ITaskRepository {

    private static final String EXECUTION_MODE_STANDARD = "STANDARD";

    private final TaskRepositoryMapper mapper;
    private final ObjectMapper objectMapper;
    private final String resolvedModel;

    public JdbcTaskRepository(TaskRepositoryMapper mapper, ObjectMapper objectMapper, String resolvedModel) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
        this.resolvedModel = resolvedModel;
    }

    @Override
    @Transactional
    public void save(HarnessTask task) {
        mapper.insertSession(new TaskSessionRow(
                task.sessionId(),
                task.workspaceId(),
                task.profileCode(),
                EXECUTION_MODE_STANDARD,
                resolvedModel,
                task.status().name(),
                task.submittedAt()));
        mapper.insertTask(new TaskRow(
                task.taskId(),
                task.sessionId(),
                task.prompt(),
                writeTools(task.enabledTools()),
                task.status().name(),
                task.submittedAt()));
    }

    @Override
    public Optional<HarnessTask> findBySessionId(String sessionId) {
        return Optional.ofNullable(mapper.selectBySessionId(sessionId)).map(this::toTask);
    }

    @Override
    @Transactional
    public boolean transition(String sessionId, HarnessStatus from, HarnessStatus to) {
        int rows = mapper.updateSessionStatus(sessionId, from.name(), to.name());
        if (rows == 0) {
            return false;
        }
        mapper.updateTaskStatus(sessionId, to.name());
        return true;
    }

    @Override
    public List<HarnessTask> findByStatus(HarnessStatus status, int limit) {
        int actual = limit > 0 ? limit : 50;
        return mapper.selectByStatus(status.name(), actual).stream().map(this::toTask).toList();
    }

    private HarnessTask toTask(TaskViewRow row) {
        return new HarnessTask(
                row.taskId(),
                row.sessionId(),
                row.prompt(),
                readTools(row.enabledToolsJson()),
                HarnessStatus.valueOf(row.status()),
                row.submittedAt(),
                row.profileCode(),
                row.workspaceId());
    }

    private String writeTools(List<String> tools) {
        try {
            return objectMapper.writeValueAsString(tools == null ? List.of() : tools);
        } catch (Exception e) {
            throw new IllegalStateException("工具列表序列化失败: " + e.getMessage(), e);
        }
    }

    private List<String> readTools(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() { });
        } catch (Exception e) {
            throw new IllegalStateException("工具列表反序列化失败: " + e.getMessage(), e);
        }
    }
}
