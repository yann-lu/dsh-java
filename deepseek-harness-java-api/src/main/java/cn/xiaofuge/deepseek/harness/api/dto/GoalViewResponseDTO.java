package cn.xiaofuge.deepseek.harness.api.dto;

import java.time.Instant;

/**
 * 目标展示响应。
 *
 * @author luyan
 */
public record GoalViewResponseDTO(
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
        Instant updatedAt,
        boolean exists
) {
    public static GoalViewResponseDTO empty(String sessionId) {
        return new GoalViewResponseDTO(sessionId, null, 0, null, null, null, null, 0, 0, false, null, null, false);
    }
}
