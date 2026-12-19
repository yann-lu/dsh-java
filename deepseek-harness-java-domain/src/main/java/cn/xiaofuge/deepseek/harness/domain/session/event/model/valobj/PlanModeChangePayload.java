package cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj;

/**
 * 计划模式变更事件载荷。
 *
 * @param mode enter / exit
 * @param plan 退出计划模式时提交的计划文本（enter 为 null）
 *
 * @author luyan
 */
public record PlanModeChangePayload(
        String mode,
        String plan
) {
}
