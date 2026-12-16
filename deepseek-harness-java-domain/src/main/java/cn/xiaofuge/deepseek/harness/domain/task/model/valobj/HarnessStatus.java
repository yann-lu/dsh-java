package cn.xiaofuge.deepseek.harness.domain.task.model.valobj;

/**
 * 任务/会话状态机的状态。
 *
 * <pre>
 * CREATED ──► PENDING_APPROVAL ──► QUEUED ──► RUNNING ──► COMPLETED
 *    └──────────────────────────────►│                 └──► FAILED
 * </pre>
 *
 * <p>提交期两道结果：免审批直接 QUEUED；要审批停在 PENDING_APPROVAL，审批通过才进 QUEUED。
 * 终态 COMPLETED / FAILED 不再迁出。</p>
 *
 * <p>数据库层也会用 {@code UPDATE ... WHERE status = ?}（CAS）做同样的限制——
 * 这里的 {@link #canTransitionTo} 是给读代码的人和单测看的状态规则，
 * 真正的并发防线在 SQL 的条件更新上。</p>
 *
 * @author luyan
 */
public enum HarnessStatus {

    CREATED,
    PENDING_APPROVAL,
    QUEUED,
    RUNNING,
    COMPLETED,
    FAILED;

    public boolean canTransitionTo(HarnessStatus target) {
        if (target == null) {
            return false;
        }
        return switch (this) {
            case CREATED -> target == PENDING_APPROVAL || target == QUEUED;
            case PENDING_APPROVAL -> target == QUEUED;
            case QUEUED -> target == RUNNING;
            case RUNNING -> target == COMPLETED || target == FAILED;
            case COMPLETED, FAILED -> false;
        };
    }

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED;
    }
}
