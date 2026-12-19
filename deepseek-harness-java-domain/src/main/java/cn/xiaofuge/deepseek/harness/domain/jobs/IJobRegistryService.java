package cn.xiaofuge.deepseek.harness.domain.jobs;

import cn.xiaofuge.deepseek.harness.domain.jobs.model.entity.JobStart;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobSnapshot;

import java.util.List;
import java.util.Optional;

/**
 * 后台任务能力端口：启动、读取、列出、取消。
 *
 * @author luyan
 */
public interface IJobRegistryService {

    JobSnapshot start(JobStart start);

    Optional<JobSnapshot> read(String id, String requestingSessionId);

    List<JobSnapshot> list(String requestingSessionId);

    boolean cancel(String id, String requestingSessionId, String reason);
}
