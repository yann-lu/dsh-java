package cn.xiaofuge.deepseek.harness.domain.goal.model.valobj;

/**
 * 目标状态机。
 *
 * @author luyan
 */
public enum GoalStatus {
    ACTIVE,
    PAUSED,
    BLOCKED,
    COMPLETED,
    CLEARED;

    public boolean isTerminal() {
        return this == COMPLETED || this == CLEARED;
    }
}
