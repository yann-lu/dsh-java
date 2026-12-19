package cn.xiaofuge.deepseek.harness.domain.goal.model.valobj;

/**
 * 目标变更命令值对象。
 *
 * @author luyan
 */
public record GoalCommandVO(
        GoalAction action,
        String goalId,
        String title,
        String description,
        String blockedReason,
        Integer maxRounds,
        Boolean continuationEnabled
) {
}
