package cn.xiaofuge.deepseek.harness.domain.goal.model.valobj;

import java.time.Instant;

/**
 * 目标当前快照。
 *
 * @author luyan
 */
public record GoalSnapshotVO(
        String sessionId,
        String goalId,
        long revision,
        String title,
        String description,
        GoalStatus status,
        String blockedReason,
        int maxRounds,
        int roundsStarted,
        boolean continuationEnabled,
        Instant createdAt,
        Instant updatedAt
) {
}
