package cn.xiaofuge.deepseek.harness.domain.tool.service;

import cn.xiaofuge.deepseek.harness.domain.goal.IGoalCommandService;
import cn.xiaofuge.deepseek.harness.domain.goal.IGoalQueryService;
import cn.xiaofuge.deepseek.harness.domain.jobs.IJobRegistryService;
import cn.xiaofuge.deepseek.harness.domain.plan.service.PlanModeService;
import cn.xiaofuge.deepseek.harness.domain.schedule.IScheduleService;
import cn.xiaofuge.deepseek.harness.domain.skill.ISkillService;
import cn.xiaofuge.deepseek.harness.domain.terminal.adapter.port.ITerminalPort;
import cn.xiaofuge.deepseek.harness.domain.todo.service.TodoWriteService;

/**
 * 可注入会话级工具目录的领域服务集合（第 11/12/14 站逐站追加）。
 * <p>任何一项为 null 时对应工具组不注册，方便单测只启用需要的工具。</p>
 */
public record SessionToolServices(
        ITerminalPort terminalPort,
        IJobRegistryService jobRegistryService,
        IGoalQueryService goalQueryService,
        IGoalCommandService goalCommandService,
        TodoWriteService todoWriteService,
        PlanModeService planModeService,
        IScheduleService scheduleService,
        ISkillService skillService
) {
    public static SessionToolServices empty() {
        return new SessionToolServices(null, null, null, null, null, null, null, null);
    }

    public SessionToolServices withRuntime(ITerminalPort terminalPort, IJobRegistryService jobRegistryService) {
        return new SessionToolServices(terminalPort, jobRegistryService, goalQueryService, goalCommandService,
                todoWriteService, planModeService, scheduleService, skillService);
    }
}
