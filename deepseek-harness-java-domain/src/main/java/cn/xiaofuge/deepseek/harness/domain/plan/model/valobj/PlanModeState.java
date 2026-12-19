package cn.xiaofuge.deepseek.harness.domain.plan.model.valobj;

/**
 * 计划模式状态。
 *
 * @author luyan
 */
public sealed interface PlanModeState permits
        PlanModeState.Off,
        PlanModeState.Planning,
        PlanModeState.Approved {

    record Off() implements PlanModeState {
    }

    record Planning() implements PlanModeState {
    }

    record Approved(String plan) implements PlanModeState {
    }
}
