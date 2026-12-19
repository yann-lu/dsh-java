package cn.xiaofuge.deepseek.harness.domain.goal.adapter.repository;

import cn.xiaofuge.deepseek.harness.domain.goal.model.entity.GoalAggregate;

import java.util.List;
import java.util.Optional;

/**
 * 目标聚合仓储接口。
 *
 * @author luyan
 */
public interface IGoalRepository {

    Optional<GoalAggregate> findBySessionId(String sessionId);

    void save(GoalAggregate aggregate);

    List<GoalAggregate> queryAll();
}
