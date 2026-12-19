package cn.xiaofuge.deepseek.harness.infrastructure.dao;

import java.time.Instant;

/**
 * harness_goal_state 行对象。
 *
 * @author luyan
 */
public record GoalStateRow(
        String sessionId,
        String goalId,
        long revision,
        String title,
        String description,
        String status,
        String blockedReason,
        int maxRounds,
        int roundsStarted,
        boolean continuationEnabled,
        Instant createdAt,
        Instant updatedAt
) {
}
