package cn.xiaofuge.deepseek.harness.domain.goal.model.entity;

import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalAction;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalCommandVO;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalSnapshotVO;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalStatus;

import java.time.Instant;
import java.util.Objects;

/**
 * 目标聚合根：目标不是普通字段，所有状态变化都必须经过这里的「动作 → 状态机」校验。
 *
 * @author luyan
 */
public record GoalAggregate(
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

    private static final int DEFAULT_MAX_ROUNDS = 256;

    public static GoalAggregate create(String sessionId, GoalCommandVO command, Instant now, long previousRevision) {
        Objects.requireNonNull(now, "now");
        requireText(sessionId, "sessionId");
        if (command == null) {
            throw new IllegalArgumentException("goal command must not be null");
        }
        String goalId = command.goalId() == null || command.goalId().isBlank()
                ? "goal-" + sessionId : command.goalId().trim();
        String title = requireText(command.title(), "title");
        int maxRounds = command.maxRounds() != null ? command.maxRounds() : DEFAULT_MAX_ROUNDS;
        boolean continuation = command.continuationEnabled() == null || command.continuationEnabled();
        return new GoalAggregate(
                sessionId,
                goalId,
                Math.max(previousRevision + 1, 1),
                title,
                trimToNull(command.description()),
                GoalStatus.ACTIVE,
                null,
                maxRounds,
                0,
                continuation,
                now,
                now
        );
    }

    public GoalAggregate transition(GoalCommandVO command, Instant now) {
        Objects.requireNonNull(now, "now");
        if (command == null || command.action() == null) {
            throw new IllegalArgumentException("goal action must not be blank");
        }
        GoalAction action = command.action();
        return switch (action) {
            case UPDATE -> {
                if (status.isTerminal()) {
                    throw new IllegalStateException("goal already finished: " + status);
                }
                yield new GoalAggregate(
                        sessionId, goalId, revision + 1,
                        command.title() != null ? requireText(command.title(), "title") : title,
                        command.description() != null ? trimToNull(command.description()) : description,
                        status,
                        command.blockedReason() != null ? trimToNull(command.blockedReason()) : blockedReason,
                        command.maxRounds() != null ? command.maxRounds() : maxRounds,
                        roundsStarted,
                        command.continuationEnabled() != null ? command.continuationEnabled() : continuationEnabled,
                        createdAt, now);
            }
            case PAUSE -> requireStatus(GoalStatus.ACTIVE).withStatus(GoalStatus.PAUSED, null, now);
            case RESUME -> {
                if (status != GoalStatus.PAUSED && status != GoalStatus.BLOCKED) {
                    throw new IllegalStateException("goal can only resume from paused or blocked state: " + status);
                }
                if (roundsStarted >= maxRounds) {
                    throw new IllegalStateException("goal rounds reached limit: " + maxRounds);
                }
                yield new GoalAggregate(
                        sessionId, goalId, revision + 1, title, description,
                        GoalStatus.ACTIVE, null, maxRounds, roundsStarted + 1, true, createdAt, now);
            }
            case COMPLETE -> requireStatus(GoalStatus.ACTIVE, GoalStatus.PAUSED, GoalStatus.BLOCKED)
                    .withStatus(GoalStatus.COMPLETED, null, now);
            case BLOCK -> {
                String reason = requireText(command.blockedReason(), "blockedReason");
                yield requireStatus(GoalStatus.ACTIVE, GoalStatus.PAUSED)
                        .withStatus(GoalStatus.BLOCKED, reason, now);
            }
            case CLEAR -> new GoalAggregate(
                    sessionId, goalId, revision + 1, title, description,
                    GoalStatus.CLEARED, null, maxRounds, roundsStarted, false, createdAt, now);
            case CREATE -> throw new IllegalStateException("goal already exists; use update instead");
        };
    }

    public GoalSnapshotVO toSnapshot() {
        return new GoalSnapshotVO(
                sessionId, goalId, revision, title, description, status, blockedReason,
                maxRounds, roundsStarted, continuationEnabled, createdAt, updatedAt);
    }

    private GoalAggregate requireStatus(GoalStatus... allowed) {
        for (GoalStatus candidate : allowed) {
            if (status == candidate) {
                return this;
            }
        }
        throw new IllegalStateException("goal state does not allow action in status: " + status);
    }

    private GoalAggregate withStatus(GoalStatus nextStatus, String nextBlockedReason, Instant now) {
        return new GoalAggregate(
                sessionId, goalId, revision + 1, title, description,
                nextStatus, nextBlockedReason, maxRounds, roundsStarted,
                continuationEnabled, createdAt, now);
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
