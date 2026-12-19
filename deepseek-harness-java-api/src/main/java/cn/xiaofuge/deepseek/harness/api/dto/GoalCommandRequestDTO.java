package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 目标变更请求。
 *
 * @author luyan
 */
public record GoalCommandRequestDTO(
        String action,
        String goalId,
        String title,
        String description,
        String blockedReason,
        Integer maxRounds,
        Boolean continuationEnabled
) {
}
