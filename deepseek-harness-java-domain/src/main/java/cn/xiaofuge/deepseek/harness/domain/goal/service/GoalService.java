package cn.xiaofuge.deepseek.harness.domain.goal.service;

import cn.xiaofuge.deepseek.harness.domain.goal.IGoalCommandService;
import cn.xiaofuge.deepseek.harness.domain.goal.IGoalQueryService;
import cn.xiaofuge.deepseek.harness.domain.goal.adapter.repository.IGoalRepository;
import cn.xiaofuge.deepseek.harness.domain.goal.model.entity.GoalAggregate;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalAction;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalCommandVO;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalSnapshotVO;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 目标领域服务：读取当前会话目标 → 驱动聚合状态机 → 落库并返回快照。
 *
 * @author luyan
 */
public class GoalService implements IGoalQueryService, IGoalCommandService {

    private final IGoalRepository goalRepository;
    private final int defaultMaxRounds;

    public GoalService(IGoalRepository goalRepository, int defaultMaxRounds) {
        this.goalRepository = goalRepository;
        this.defaultMaxRounds = defaultMaxRounds > 0 ? defaultMaxRounds : 256;
    }

    @Override
    public Optional<GoalSnapshotVO> getGoal(String sessionId) {
        validateSession(sessionId);
        return goalRepository.findBySessionId(sessionId).map(GoalAggregate::toSnapshot);
    }

    @Override
    public List<GoalSnapshotVO> listGoals() {
        return goalRepository.queryAll().stream().map(GoalAggregate::toSnapshot).toList();
    }

    @Override
    public GoalSnapshotVO apply(String sessionId, GoalCommandVO command) {
        validateSession(sessionId);
        GoalCommandVO normalized = normalize(command);
        Instant now = Instant.now();
        Optional<GoalAggregate> current = goalRepository.findBySessionId(sessionId);
        GoalAggregate updated;
        if (normalized.action() == GoalAction.CREATE) {
            if (current.isPresent() && !current.get().status().isTerminal()) {
                throw new IllegalStateException("active goal already exists for session: " + sessionId);
            }
            long previousRevision = current.map(GoalAggregate::revision).orElse(0L);
            updated = GoalAggregate.create(sessionId, normalized, now, previousRevision);
        } else {
            GoalAggregate aggregate = current.orElseThrow(
                    () -> new IllegalStateException("goal not found for session: " + sessionId));
            updated = aggregate.transition(normalized, now);
        }
        goalRepository.save(updated);
        return updated.toSnapshot();
    }

    private GoalCommandVO normalize(GoalCommandVO command) {
        if (command == null) {
            throw new IllegalArgumentException("goal command must not be null");
        }
        if (command.action() == null) {
            throw new IllegalArgumentException("goal action must not be blank");
        }
        return new GoalCommandVO(
                command.action(),
                trimToNull(command.goalId()),
                trimToNull(command.title()),
                trimToNull(command.description()),
                trimToNull(command.blockedReason()),
                command.maxRounds() != null ? command.maxRounds() : defaultMaxRounds,
                command.continuationEnabled() == null ? Boolean.TRUE : command.continuationEnabled());
    }

    private static void validateSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be blank");
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
