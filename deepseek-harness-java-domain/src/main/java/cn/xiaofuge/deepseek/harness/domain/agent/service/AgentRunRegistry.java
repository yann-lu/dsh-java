package cn.xiaofuge.deepseek.harness.domain.agent.service;

import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentRun;
import cn.xiaofuge.deepseek.harness.domain.agent.service.run.RuntimeApprovalBroker;
import cn.xiaofuge.deepseek.harness.domain.jobs.IJobRegistryService;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobSnapshot;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobStatus;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.terminal.adapter.port.ITerminalPort;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalReadResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSendResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSessionSnapshotVO;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.ToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookService;
import cn.xiaofuge.deepseek.harness.domain.tool.sandbox.SandboxMode;
import cn.xiaofuge.deepseek.harness.domain.tool.service.AgentToolCatalog;
import cn.xiaofuge.deepseek.harness.domain.tool.service.MatrixRuntimeApprovalGate;
import cn.xiaofuge.deepseek.harness.domain.tool.service.PermissionMatrix;
import cn.xiaofuge.deepseek.harness.domain.tool.service.RuntimeApprovalGate;
import cn.xiaofuge.deepseek.harness.domain.tool.service.SessionToolServices;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolCallExecutor;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agent 实例注册表：按 agentId 存放「活着的」AgentRun。
 *
 * <p>第 06 站它多了一个职责：<b>给每个实例配一套「工具环境」</b>——
 * 工具注册表（带沙箱策略）、执行器（带审批门禁和 Hook）、以及会话级审批门禁本身。</p>
 *
 * <p><b>为什么 key 是 agentId 而不是 sessionId</b>：sessionId 是<b>结果</b>——它在
 * 创建实例时才产生，客户端一开始并不知道。而 agentId 是<b>客户端给的</b>，
 * 它是「我要跟哪个助手说话」的标识。用结果当 key 会让调用方无从查起。</p>
 *
 * <p><b>并发策略</b>：{@code computeIfAbsent} 保证同一个 agentId 只建一个实例；
 * 实例内部的「是否在跑」由 {@link AgentRun#tryEnterRunning()} 的 synchronized 管。</p>
 *
 * <p><b>没有淘汰</b>：Map 会一直长。本地单用户没问题；第 07 站的持久化会顺带解决。</p>
 *
 * <p><b>装配的可选性</b>：权限矩阵、Broker、Hook 都可以不传（单测就是这样）。
 * 不传时行为退化为第 05 站：不审批、不 Hook、沙箱仍按工作区写。</p>
 *
 * @author luyan
 */
public class AgentRunRegistry {

    /** 单个工具的默认超时；工具阻塞不该拖死整轮对话。 */
    private static final long TOOL_TIMEOUT_MS = 120_000L;

    private final Map<String, AgentRun> runs = new ConcurrentHashMap<>();

    /** 可选的全局共享工具（第 12 站的插件工具会挂在这里）。 */
    private final ToolRegistry sharedRegistry;
    /** 哪些工具需要人工审批。 */
    private final PermissionMatrix permissionMatrix;
    /** 挂起/唤醒的协调者；为空表示不接审批。 */
    private final RuntimeApprovalBroker approvalBroker;
    /** PRE/POST 工具 Hook；可为空。 */
    private final HookService hookService;
    /** 会话默认沙箱模式。 */
    private final SandboxMode sandboxMode;

    /** 终端会话端口（第 11 站，可为空：单测不启用终端工具）。 */
    private final ITerminalPort terminalPort;
    /** 后台任务注册表（第 11 站，可为空）。 */
    private final IJobRegistryService jobRegistryService;
    /** 第 12 站起的领域工具服务集合（goal/todo/plan/schedule）。 */
    private final SessionToolServices toolServices;
    /** 每个会话通过工具打开的终端会话 id，用于取消/结束时回收。 */
    private final Map<String, Set<String>> sessionTerminals = new ConcurrentHashMap<>();

    /** 会话级工具装配复用同一套目录逻辑，避免两处各写一遍注册清单。 */
    private final AgentToolCatalog toolCatalog = new AgentToolCatalog();

    public AgentRunRegistry() {
        this(null, PermissionMatrix.empty(), null, null, SandboxMode.WORKSPACE_WRITE);
    }

    public AgentRunRegistry(ToolRegistry sharedRegistry) {
        this(sharedRegistry, PermissionMatrix.empty(), null, null, SandboxMode.WORKSPACE_WRITE);
    }

    public AgentRunRegistry(ToolRegistry sharedRegistry,
                            PermissionMatrix permissionMatrix,
                            RuntimeApprovalBroker approvalBroker,
                            HookService hookService,
                            SandboxMode sandboxMode) {
        this(sharedRegistry, permissionMatrix, approvalBroker, hookService, sandboxMode, null, null);
    }

    public AgentRunRegistry(ToolRegistry sharedRegistry,
                            PermissionMatrix permissionMatrix,
                            RuntimeApprovalBroker approvalBroker,
                            HookService hookService,
                            SandboxMode sandboxMode,
                            ITerminalPort terminalPort,
                            IJobRegistryService jobRegistryService) {
        this(sharedRegistry, permissionMatrix, approvalBroker, hookService, sandboxMode,
                new SessionToolServices(terminalPort, jobRegistryService, null, null, null, null, null, null));
    }

    public AgentRunRegistry(ToolRegistry sharedRegistry,
                            PermissionMatrix permissionMatrix,
                            RuntimeApprovalBroker approvalBroker,
                            HookService hookService,
                            SandboxMode sandboxMode,
                            SessionToolServices toolServices) {
        this.sharedRegistry = sharedRegistry;
        this.permissionMatrix = permissionMatrix == null ? PermissionMatrix.empty() : permissionMatrix;
        this.approvalBroker = approvalBroker;
        this.hookService = hookService;
        this.sandboxMode = sandboxMode == null ? SandboxMode.WORKSPACE_WRITE : sandboxMode;
        this.toolServices = toolServices == null ? SessionToolServices.empty() : toolServices;
        this.terminalPort = this.toolServices.terminalPort();
        this.jobRegistryService = this.toolServices.jobRegistryService();
    }

    /**
     * 取已有实例，没有就创建。
     *
     * @param agentId      客户端给的助手标识
     * @param requestedCwd 请求指定的工作目录，null 时用进程目录
     */
    public AgentRun resolve(String agentId, Path requestedCwd) {
        return runs.computeIfAbsent(agentId, id -> create(id, normalized(requestedCwd)));
    }

    public Optional<AgentRun> find(String agentId) {
        return Optional.ofNullable(runs.get(agentId));
    }

    public List<AgentRun> list() {
        return List.copyOf(runs.values());
    }

    /**
     * 换工作目录。cwd 变了必须重建工具——工具在构造时就捕获了 cwd，
     * 只改 AgentRun 上的字段是无效的（见 {@link AgentRun#rebind}）。
     */
    public Optional<AgentRun> updateCwd(String agentId, Path newCwd) {
        AgentRun run = runs.get(agentId);
        if (run == null) {
            return Optional.empty();
        }
        Path cwd = normalized(newCwd);
        ToolRegistry registry = buildRegistry(cwd, run.sessionId(), run.sessionLog());
        run.rebind(cwd, registry, newExecutor(registry, run.sessionLog(), run.approvalGate()));
        return Optional.of(run);
    }

    public Optional<AgentRun> findBySessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        return runs.values().stream().filter(run -> sessionId.equals(run.sessionId())).findFirst();
    }

    /**
     * 取消：本轮正在跑的话，把它标记回 IDLE；同时关闭该会话打开的终端并终止仍在跑的后台任务。
     */
    public boolean cancel(String agentId) {
        AgentRun run = runs.get(agentId);
        if (run == null) {
            return false;
        }
        run.requestCancel();
        cleanupSessionResources(run.sessionId());
        return true;
    }

    private void cleanupSessionResources(String sessionId) {
        Set<String> terminalIds = sessionTerminals.remove(sessionId);
        if (terminalIds != null && terminalPort != null) {
            for (String terminalId : List.copyOf(terminalIds)) {
                try {
                    terminalPort.close(terminalId);
                } catch (RuntimeException ignored) {
                    // 终端可能已提前退出，清理失败不阻塞取消流程
                }
            }
        }
        if (jobRegistryService != null && sessionId != null) {
            for (JobSnapshot job : jobRegistryService.list(sessionId)) {
                if (job.status() == JobStatus.RUNNING) {
                    jobRegistryService.cancel(job.id(), sessionId, "agent cancelled");
                }
            }
        }
    }

    /** 从已持久化的事件重建一个实例（第 07 站会话恢复的入口，现在先把形状定下来）。 */
    public AgentRun restore(String agentId, String sessionId, List<SessionEvent> events, Path cwd) {
        SessionLog log = new SessionLog(sessionId);
        log.restore(events);
        Path resolved = normalized(cwd);
        ToolRegistry registry = buildRegistry(resolved, sessionId, log);
        RuntimeApprovalGate gate = buildGate(sessionId);
        AgentRun run = new AgentRun(agentId, sessionId, log, resolved, registry,
                newExecutor(registry, log, gate));
        run.approvalGate(gate);
        // 恢复出来的事件本来就在库里，不能再落一遍——否则下次 Collect 会重复插
        run.persistedSeq(log.lastSeq());
        runs.put(agentId, run);
        return run;
    }

    private AgentRun create(String agentId, Path cwd) {
        SessionLog sessionLog = new SessionLog(UUID.randomUUID().toString());
        ToolRegistry registry = buildRegistry(cwd, sessionLog.sessionId(), sessionLog);
        RuntimeApprovalGate gate = buildGate(sessionLog.sessionId());
        AgentRun run = new AgentRun(agentId, sessionLog.sessionId(), sessionLog, cwd, registry,
                newExecutor(registry, sessionLog, gate));
        run.approvalGate(gate);
        return run;
    }

    /**
     * 每会话一个审批门禁。没接 Broker 时返回 null（执行器会用 allowAll），
     * 行为退化为第 05 站。
     */
    private RuntimeApprovalGate buildGate(String sessionId) {
        if (approvalBroker == null) {
            return null;
        }
        return new MatrixRuntimeApprovalGate(permissionMatrix, sessionId,
                approvalBroker::requestApproval);
    }

    /**
     * 建一个执行器并把 Hook 与审批门禁接上。
     *
     * <p>门禁是<b>每会话一个</b>：它记着「本会话放行过哪些工具」。Broker/Hook 是全局的
     * （Broker 只是中转站，Hook 是无状态的规则集合），共享没问题。</p>
     */
    private ToolCallExecutor newExecutor(ToolRegistry registry, SessionLog session,
                                         RuntimeApprovalGate gate) {
        ToolCallExecutor executor = new ToolCallExecutor(registry, session, TOOL_TIMEOUT_MS);
        if (hookService != null) {
            executor.setHookService(hookService);
        }
        if (gate != null) {
            executor.setApprovalGate(gate);
        }
        return executor;
    }

    /**
     * 装一个会话级工具目录（含沙箱策略）。
     *
     * <p>工具实例不能共享：它们绑定了 cwd 和沙箱模式，是有状态的。两个不同工作区的会话
     * 共用一个 FsWriteTool，文件会写到同一个地方——这种 bug 极难查，因为两边代码都对。</p>
     */
    private ToolRegistry buildRegistry(Path cwd, String sessionId, SessionLog sessionLog) {
        SessionToolServices effective = new SessionToolServices(
                trackingTerminalPort(sessionId),
                toolServices.jobRegistryService(),
                toolServices.goalQueryService(),
                toolServices.goalCommandService(),
                toolServices.todoWriteService(),
                toolServices.planModeService(),
                toolServices.scheduleService(),
                toolServices.skillService());
        return toolCatalog.createRegistry(cwd, sharedRegistry, sandboxMode,
                sessionId, sessionLog, effective);
    }

    /** 包一层端口：记录每个会话打开过哪些终端，取消时按会话统一回收。 */
    private ITerminalPort trackingTerminalPort(String sessionId) {
        ITerminalPort delegate = terminalPort;
        if (delegate == null) {
            return null;
        }
        return new ITerminalPort() {
            @Override
            public TerminalSessionSnapshotVO open(String name, String cwd) {
                TerminalSessionSnapshotVO snapshot = delegate.open(name, cwd);
                sessionTerminals.computeIfAbsent(sessionId, id -> ConcurrentHashMap.newKeySet())
                        .add(snapshot.sessionId());
                return snapshot;
            }

            @Override
            public TerminalSendResultVO send(String sessionId0, String command, long timeoutMs) {
                return delegate.send(sessionId0, command, timeoutMs);
            }

            @Override
            public TerminalReadResultVO read(String sessionId0, int maxChars) {
                return delegate.read(sessionId0, maxChars);
            }

            @Override
            public TerminalSessionSnapshotVO close(String sessionId0) {
                Set<String> ids = sessionTerminals.get(sessionId);
                if (ids != null) {
                    ids.remove(sessionId0);
                }
                return delegate.close(sessionId0);
            }

            @Override
            public List<TerminalSessionSnapshotVO> list() {
                return delegate.list();
            }
        };
    }

    private static Path normalized(Path cwd) {
        return cwd != null ? cwd.toAbsolutePath().normalize()
                : Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
    }
}
