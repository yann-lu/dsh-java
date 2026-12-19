package cn.xiaofuge.deepseek.harness.domain.goal;

import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalSnapshotVO;

import java.util.Optional;

/**
 * 目标查询服务接口。
 *
 * @author luyan
 */
public interface IGoalQueryService {

    Optional<GoalSnapshotVO> getGoal(String sessionId);

    default java.util.List<GoalSnapshotVO> listGoals() {
        return java.util.List.of();
    }
}
