package cn.xiaofuge.deepseek.harness.domain.plan.service;

import cn.xiaofuge.deepseek.harness.domain.plan.model.valobj.PlanModeState;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory;

/**
 * 计划模式领域服务：状态由会话事件折叠，重启也能恢复。
 * <p>计划模式只改变提示词与工具使用约束，不另开一条 Agent。</p>
 *
 * @author luyan
 */
public class PlanModeService {

    public void enterPlanMode(SessionLog session) {
        if (session == null) {
            throw new IllegalArgumentException("session must not be null");
        }
        session.append(SessionEventFactory.planModeEnter());
    }

    public void submitPlan(SessionLog session, String plan) {
        if (session == null) {
            throw new IllegalArgumentException("session must not be null");
        }
        if (plan == null || plan.isBlank()) {
            throw new IllegalArgumentException("plan must not be blank");
        }
        session.append(SessionEventFactory.planModeExit(plan.trim()));
    }

    public PlanModeState foldState(SessionLog session) {
        if (session == null) {
            throw new IllegalArgumentException("session must not be null");
        }
        PlanModeState state = new PlanModeState.Off();
        for (SessionEvent event : session.events()) {
            if (event instanceof SessionEvent.PlanModeChange change) {
                if ("enter".equals(change.data().mode())) {
                    state = new PlanModeState.Planning();
                } else if ("exit".equals(change.data().mode())) {
                    state = new PlanModeState.Approved(change.data().plan());
                }
            }
        }
        return state;
    }

    /** 计划模式下的提示词附加段：要求先给步骤、不要直接动手。 */
    public String promptInstruction(SessionLog session) {
        if (!(foldState(session) instanceof PlanModeState.Planning)) {
            return null;
        }
        return """
                ## 计划模式
                当前处于计划模式：先输出清晰的执行步骤与取舍，等待用户确认；不要直接调用会修改文件或执行命令的工具。
                方案确定后调用 exit_plan_mode 工具提交计划。""";
    }
}
