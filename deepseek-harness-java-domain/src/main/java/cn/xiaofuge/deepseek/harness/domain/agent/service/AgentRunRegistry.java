package cn.xiaofuge.deepseek.harness.domain.agent.service;

import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentRun;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.ToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.service.AgentToolCatalog;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolCallExecutor;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agent 实例注册表：按 agentId 存放「活着的」AgentRun。
 *
 * <p>这个类是第 05 站和 04 站最本质的差别。04 站每次请求都是「新建 SessionLog →
 * 跑一轮 → 丢掉」，所以同一个 agentId 说第二句话时，模型看不到第一句话。
 * 这里把实例存起来，第二句话就接着同一个 {@link SessionLog} 往下写。</p>
 *
 * <p><b>为什么 key 是 agentId 而不是 sessionId</b>：sessionId 是<b>结果</b>——它在
 * 创建实例时才产生，客户端一开始并不知道。而 agentId 是<b>客户端给的</b>，
 * 它是「我要跟哪个助手说话」的标识。用结果当 key 会让调用方无从查起。</p>
 *
 * <p><b>并发策略</b>：{@code computeIfAbsent} 保证同一个 agentId 只建一个实例；
 * 实例内部的「是否在跑」由 {@link AgentRun#tryEnterRunning()} 的 synchronized 管。
 * 两层分工不同：这里防重复创建，那里防同实例并发跑两轮。</p>
 *
 * <p><b>没有淘汰</b>：Map 会一直长。这在本地单用户场景没问题，多用户部署必须换成
 * 带 TTL 的存储（第 07 站的持久化会顺带解决——实例可以从事件日志重建，不占内存）。</p>
 *
 * @author luyan
 */
public class AgentRunRegistry {

    /** 单个工具的默认超时；工具阻塞不该拖死整轮对话。 */
    private static final long TOOL_TIMEOUT_MS = 120_000L;

    private final Map<String, AgentRun> runs = new ConcurrentHashMap<>();

    /** 可选的全局共享工具（第 12 站的插件工具会挂在这里）。 */
    private final ToolRegistry sharedRegistry;

    /** 会话级工具装配复用同一套目录逻辑，避免两处各写一遍注册清单。 */
    private final AgentToolCatalog toolCatalog = new AgentToolCatalog();

    public AgentRunRegistry() {
        this(null);
    }

    public AgentRunRegistry(ToolRegistry sharedRegistry) {
        this.sharedRegistry = sharedRegistry;
    }

    /**
     * 取已有实例，没有就创建。
     *
     * @param agentId     客户端给的助手标识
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
     *
     * @return 更新后的实例；不存在则返回 empty（不隐式创建，避免打错 id 就在磁盘上建目录）
     */
    public Optional<AgentRun> updateCwd(String agentId, Path newCwd) {
        AgentRun run = runs.get(agentId);
        if (run == null) {
            return Optional.empty();
        }
        Path cwd = normalized(newCwd);
        ToolRegistry registry = buildRegistry(cwd);
        run.rebind(cwd, registry, new ToolCallExecutor(registry, run.sessionLog(), TOOL_TIMEOUT_MS));
        return Optional.of(run);
    }

    /**
     * 取消：本轮正在跑的话，把它标记回 IDLE。
     *
     * <p>这里<b>不做</b>线程中断。第 04 站的 ReactLoopAgent 是同步跑完一轮的，
     * 没有可供中断的令牌；真正的取消需要把循环改成「可被 AtomicBoolean 打断」，
     * 那是第 08 站任务生命周期的事。现在能做的只是把状态放开，让下一轮可以进来。</p>
     */
    public boolean cancel(String agentId) {
        AgentRun run = runs.get(agentId);
        if (run == null) {
            return false;
        }
        run.backToIdle();
        return true;
    }

    /** 从已持久化的事件重建一个实例（第 07 站会话恢复的入口，现在先把形状定下来）。 */
    public AgentRun restore(String agentId, String sessionId, List<SessionEvent> events, Path cwd) {
        SessionLog log = new SessionLog(sessionId);
        log.restore(events);
        Path resolved = normalized(cwd);
        ToolRegistry registry = buildRegistry(resolved);
        AgentRun run = new AgentRun(agentId, sessionId, log, resolved, registry,
                new ToolCallExecutor(registry, log, TOOL_TIMEOUT_MS));
        // 恢复出来的事件本来就在库里，不能再落一遍——否则下次 Collect 会重复插
        run.persistedSeq(log.lastSeq());
        runs.put(agentId, run);
        return run;
    }

    private AgentRun create(String agentId, Path cwd) {
        ToolRegistry registry = buildRegistry(cwd);
        SessionLog sessionLog = new SessionLog(UUID.randomUUID().toString());
        return new AgentRun(agentId, sessionLog.sessionId(), sessionLog, cwd, registry,
                new ToolCallExecutor(registry, sessionLog, TOOL_TIMEOUT_MS));
    }

    /**
     * 装一个会话级工具目录。
     *
     * <p>为什么工具实例不能共享：它们绑定了 cwd，是有状态的。两个不同工作区的会话
     * 共用一个 FsWriteTool，文件会写到同一个地方——这种 bug 极难查，因为两边代码都对。</p>
     */
    private ToolRegistry buildRegistry(Path cwd) {
        return toolCatalog.createRegistry(cwd, sharedRegistry);
    }

    private static Path normalized(Path cwd) {
        return cwd != null ? cwd.toAbsolutePath().normalize()
                : Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
    }
}
