package cn.xiaofuge.deepseek.harness.domain.task.adapter.repository;

import cn.xiaofuge.deepseek.harness.domain.task.model.entity.HarnessTask;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.HarnessStatus;

import java.util.List;
import java.util.Optional;

/**
 * 任务持久化端口（六边形里侧）。
 *
 * <p>除了 CRUD 之外最关键的其实是 {@link #transition} 的 CAS 语义：
 * {@code UPDATE ... WHERE status = from}。它同时承担三件事——状态机约束、
 * 并发下「只有一个人能推进」、重复调用的幂等基础。</p>
 *
 * @author luyan
 */
public interface ITaskRepository {

    /** 新建任务：任务行 + 会话行在同一个事务里 Insert。 */
    void save(HarnessTask task);

    Optional<HarnessTask> findBySessionId(String sessionId);

    /**
     * 条件迁移：只有当前状态等于 {@code from} 才改成 {@code to}。
     *
     * @return true = 本次迁移由我完成；false = 状态不对或已被别人推进
     */
    boolean transition(String sessionId, HarnessStatus from, HarnessStatus to);

    List<HarnessTask> findByStatus(HarnessStatus status, int limit);
}
