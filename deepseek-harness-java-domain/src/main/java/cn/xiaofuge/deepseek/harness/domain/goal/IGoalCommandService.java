package cn.xiaofuge.deepseek.harness.domain.goal;

import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalCommandVO;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalSnapshotVO;

/**
 * 目标命令服务接口。
 *
 * @author luyan
 */
public interface IGoalCommandService {

    GoalSnapshotVO apply(String sessionId, GoalCommandVO command);
}
