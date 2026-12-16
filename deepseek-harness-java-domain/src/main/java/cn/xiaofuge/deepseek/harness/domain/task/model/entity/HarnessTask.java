package cn.xiaofuge.deepseek.harness.domain.task.model.entity;

import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.HarnessStatus;

import java.time.Instant;
import java.util.List;

/**
 * 一条已提交的任务：谁（会话）、要做什么（prompt）、允许用哪些工具、现在走到状态机的哪一步。
 *
 * <p>对应两张表：{@code harness_task} 存 payload（prompt / enabled_tools_json），
 * {@code harness_session} 存状态与归属（status / profile / workspace）。
 * <b>status 只认 {@code harness_session} 这一份</b>；任务表的 status 列是同事务写下的镜像，
 * 查询时用 JOIN 从会话表取，避免两份真相打架。</p>
 *
 * @author luyan
 */
public record HarnessTask(
        String taskId,
        String sessionId,
        String prompt,
        List<String> enabledTools,
        HarnessStatus status,
        Instant submittedAt,
        String profileCode,
        String workspaceId
) {
    public HarnessTask {
        enabledTools = enabledTools == null ? List.of() : List.copyOf(enabledTools);
    }

    public HarnessTask withStatus(HarnessStatus newStatus) {
        return new HarnessTask(taskId, sessionId, prompt, enabledTools, newStatus, submittedAt,
                profileCode, workspaceId);
    }
}
