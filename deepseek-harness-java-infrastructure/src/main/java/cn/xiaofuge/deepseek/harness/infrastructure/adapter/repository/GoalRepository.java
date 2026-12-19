package cn.xiaofuge.deepseek.harness.infrastructure.adapter.repository;

import cn.xiaofuge.deepseek.harness.domain.goal.adapter.repository.IGoalRepository;
import cn.xiaofuge.deepseek.harness.domain.goal.model.entity.GoalAggregate;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalStatus;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.GoalStateMapper;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.GoalStateRow;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 目标聚合 JDBC 仓储：每会话一行快照，整体覆盖写。
 *
 * @author luyan
 */
@Repository
public class GoalRepository implements IGoalRepository {

    private final GoalStateMapper mapper;

    public GoalRepository(GoalStateMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<GoalAggregate> findBySessionId(String sessionId) {
        return Optional.ofNullable(mapper.selectBySessionId(sessionId)).map(GoalRepository::toAggregate);
    }

    @Override
    public void save(GoalAggregate aggregate) {
        mapper.save(new GoalStateRow(
                aggregate.sessionId(),
                aggregate.goalId(),
                aggregate.revision(),
                aggregate.title(),
                aggregate.description(),
                aggregate.status().name(),
                aggregate.blockedReason(),
                aggregate.maxRounds(),
                aggregate.roundsStarted(),
                aggregate.continuationEnabled(),
                aggregate.createdAt(),
                aggregate.updatedAt()));
    }

    @Override
    public List<GoalAggregate> queryAll() {
        return mapper.selectAll().stream().map(GoalRepository::toAggregate).toList();
    }

    private static GoalAggregate toAggregate(GoalStateRow row) {
        return new GoalAggregate(
                row.sessionId(),
                row.goalId(),
                row.revision(),
                row.title(),
                row.description(),
                GoalStatus.valueOf(row.status()),
                row.blockedReason(),
                row.maxRounds(),
                row.roundsStarted(),
                row.continuationEnabled(),
                row.createdAt(),
                row.updatedAt());
    }
}
