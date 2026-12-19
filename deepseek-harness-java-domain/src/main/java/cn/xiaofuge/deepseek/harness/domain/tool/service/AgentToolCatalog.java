package cn.xiaofuge.deepseek.harness.domain.tool.service;

import cn.xiaofuge.deepseek.harness.domain.jobs.IJobRegistryService;
import cn.xiaofuge.deepseek.harness.domain.plan.ExitPlanModeTool;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.todo.service.TodoWriteTool;
import cn.xiaofuge.deepseek.harness.domain.tool.goal.GoalTools;
import cn.xiaofuge.deepseek.harness.domain.tool.schedule.ScheduleTools;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.CompositeToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.ToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.fs.FsReadTool;
import cn.xiaofuge.deepseek.harness.domain.tool.fs.FsWriteTool;
import cn.xiaofuge.deepseek.harness.domain.tool.jobs.JobKillTool;
import cn.xiaofuge.deepseek.harness.domain.tool.jobs.JobListTool;
import cn.xiaofuge.deepseek.harness.domain.tool.jobs.JobOutputTool;
import cn.xiaofuge.deepseek.harness.domain.tool.jobs.JobRunTool;
import cn.xiaofuge.deepseek.harness.domain.tool.sandbox.SandboxMode;
import cn.xiaofuge.deepseek.harness.domain.tool.sandbox.SandboxPolicy;
import cn.xiaofuge.deepseek.harness.domain.tool.shell.DangerousCommandGuard;
import cn.xiaofuge.deepseek.harness.domain.tool.shell.LocalShellRunner;
import cn.xiaofuge.deepseek.harness.domain.tool.shell.ShellExecuteTool;
import cn.xiaofuge.deepseek.harness.domain.terminal.adapter.port.ITerminalPort;
import cn.xiaofuge.deepseek.harness.domain.tool.terminal.TerminalTools;

import java.nio.file.Path;

/**
 * 为一个会话装配内置工具集。
 *
 * <p>为什么是「每个会话一份」：这些工具绑定了会话的 cwd、沙箱策略和 sessionId
 * （Job 归属、终端清理都按会话区分），天生带状态，不能全局共用一个实例。</p>
 *
 * <p>第 11 站起在这里追加两组工具：终端组（terminal_*，绑定会话 cwd 作为工作目录边界）
 * 与后台任务组（job_*，绑定当前 sessionId 作为 owner）。</p>
 *
 * @author luyan
 */
public class AgentToolCatalog {

    public ToolRegistry createRegistry(Path cwd, ToolRegistry sharedRegistry) {
        return createRegistry(cwd, sharedRegistry, SandboxMode.WORKSPACE_WRITE,
                null, (SessionLog) null, SessionToolServices.empty());
    }

    public ToolRegistry createRegistry(Path cwd, ToolRegistry sharedRegistry, SandboxMode sandboxMode) {
        return createRegistry(cwd, sharedRegistry, sandboxMode,
                null, (SessionLog) null, SessionToolServices.empty());
    }

    public ToolRegistry createRegistry(Path cwd, ToolRegistry sharedRegistry, SandboxMode sandboxMode,
                                       String sessionId, ITerminalPort terminalPort,
                                       IJobRegistryService jobRegistryService) {
        return createRegistry(cwd, sharedRegistry, sandboxMode, sessionId, null,
                new SessionToolServices(terminalPort, jobRegistryService, null, null, null, null, null, null));
    }

    public ToolRegistry createRegistry(Path cwd, ToolRegistry sharedRegistry, SandboxMode sandboxMode,
                                       String sessionId, SessionLog session, SessionToolServices services) {
        SessionToolServices resolved = services == null ? SessionToolServices.empty() : services;
        ITerminalPort terminalPort = resolved.terminalPort();
        IJobRegistryService jobRegistryService = resolved.jobRegistryService();
        SandboxPolicy sandbox = SandboxPolicy.of(cwd, sandboxMode);
        LocalShellRunner shellRunner = new LocalShellRunner();

        InMemoryToolRegistry local = new InMemoryToolRegistry();
        local.register(new FsReadTool(cwd));
        local.register(new FsWriteTool(cwd, sandbox));
        local.register(new ShellExecuteTool(cwd, sandbox, shellRunner, new DangerousCommandGuard()));

        if (terminalPort != null) {
            local.register(new TerminalTools.Open(terminalPort, cwd));
            local.register(new TerminalTools.Send(terminalPort));
            local.register(new TerminalTools.Read(terminalPort));
            local.register(new TerminalTools.Close(terminalPort));
            local.register(new TerminalTools.ListSessions(terminalPort));
        }
        if (jobRegistryService != null) {
            String ownerSessionId = sessionId == null ? "" : sessionId;
            local.register(new JobRunTool(jobRegistryService, shellRunner, ownerSessionId, cwd.toString()));
            local.register(new JobListTool(jobRegistryService, ownerSessionId));
            local.register(new JobOutputTool(jobRegistryService, ownerSessionId));
            local.register(new JobKillTool(jobRegistryService, ownerSessionId));
        }
        String ownerSessionId = sessionId == null ? "" : sessionId;
        if (resolved.goalQueryService() != null) {
            local.register(new GoalTools.Get(resolved.goalQueryService(), ownerSessionId));
        }
        if (resolved.goalCommandService() != null) {
            local.register(new GoalTools.Create(resolved.goalCommandService(), ownerSessionId));
            local.register(new GoalTools.Update(resolved.goalCommandService(), ownerSessionId));
        }
        if (resolved.scheduleService() != null) {
            local.register(new ScheduleTools.Create(resolved.scheduleService(), ownerSessionId));
            local.register(new ScheduleTools.ListAll(resolved.scheduleService(), ownerSessionId));
            local.register(new ScheduleTools.Delete(resolved.scheduleService(), ownerSessionId));
        }
        if (session != null && resolved.todoWriteService() != null) {
            local.register(new TodoWriteTool(session, false, resolved.todoWriteService()));
        }
        if (session != null && resolved.planModeService() != null) {
            local.register(new ExitPlanModeTool(session, resolved.planModeService()));
        }
        if (resolved.skillService() != null) {
            local.register(new cn.xiaofuge.deepseek.harness.domain.tool.skill.SkillTool(resolved.skillService(), cwd));
        }

        if (sharedRegistry == null) {
            return local;
        }
        return new CompositeToolRegistry(local, sharedRegistry);
    }
}
