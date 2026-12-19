package cn.xiaofuge.deepseek.harness.domain.agent.model.entity;

import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.ApprovalMode;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.ToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.service.MatrixRuntimeApprovalGate;
import cn.xiaofuge.deepseek.harness.domain.tool.service.RuntimeApprovalGate;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolCallExecutor;

import java.nio.file.Path;
import java.util.Objects;

/**
 * 一个「活着的」Agent 实例：同一个 agentId 的多轮对话都落在它身上。
 *
 * <p>和第 04 站最大的区别是<b>生命周期</b>。04 站每次请求都新建 SessionLog、新建注册表、
 * 新建执行器，请求结束全部丢弃——所以「同一会话的第二句话」是接不上第一句的。
 * 这里把这四样东西绑成一个实例，按 agentId 存放在 Map 里，于是：</p>
 *
 * <ul>
 *   <li>{@link #sessionLog()} 跨轮复用 → seq 连续、事件可回放整段对话；</li>
 *   <li>{@link #sessionId()} 稳定 → 前端能拿同一个 id 重连；</li>
 *   <li>工具绑定的 cwd 跟着实例走 → 换工作区时整体重建（见 {@code rebind}）。</li>
 * </ul>
 *
 * <p>{@link Phase} 只有 IDLE / RUNNING 两个值。为什么需要它：流式的 sink 是<b>单实例字段</b>，
 * 同一 Agent 同时接两条流会互相覆盖——后到的请求会把先到的 delta 推到错误的连接上。
 * 所以 Resolve 节点在 RUNNING 时直接拒绝，而不是让它排队（排队会让前端毫无反馈地干等）。</p>
 *
 * @author luyan
 */
public class AgentRun {

    /** Agent 是否正在跑一轮。MAINTENANCE 留给第 07 站的压缩/落库，本站不做。 */
    public enum Phase {
        IDLE,
        RUNNING
    }

    private final String agentId;
    private final String sessionId;

    /**
     * 跨轮复用的事件账本。注意它是<b>追加式</b>的：第二轮的 user 消息接在第一轮 turnEnd 后面，
     * 而不是新开一本账——这正是事件溯源「一段对话就是一条事件流」的含义。
     */
    private final SessionLog sessionLog;

    private Path cwd;
    private ToolRegistry registry;
    private ToolCallExecutor executor;
    private String approvalMode;
    private Phase phase = Phase.IDLE;
    private volatile Thread runnerThread;

    /**
     * 本会话的审批门禁（第 06 站）。
     *
     * <p>它必须<b>跟着实例走</b>而不是全局一个：门禁内部记着「本会话已放行哪些工具」，
     * 全局共享会让 A 会话点了「本会话放行」，B 会话跟着受益。可为空——没有审批配置时
     * 执行器用 allowAll。</p>
     */
    private RuntimeApprovalGate approvalGate;

    /**
     * 已落进 {@code ISessionEventStore} 的最大 seq。
     *
     * <p>为什么需要它：会话复用后 SessionLog 是<b>一条持续变长的流</b>，
     * 第二轮若再「整本账 append 一遍」，库里就会出现两份 seq=1..N 的事件，
     * 回放时同一句话被渲染两次。所以每轮只落增量：seq 大于这个值的那些。</p>
     */
    private long persistedSeq;

    public AgentRun(String agentId, String sessionId, SessionLog sessionLog, Path cwd,
                    ToolRegistry registry, ToolCallExecutor executor) {
        this.agentId = Objects.requireNonNull(agentId, "agentId");
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.sessionLog = Objects.requireNonNull(sessionLog, "sessionLog");
        this.cwd = Objects.requireNonNull(cwd, "cwd");
        this.registry = registry;
        this.executor = executor;
    }

    public String agentId() {
        return agentId;
    }

    public String sessionId() {
        return sessionId;
    }

    public SessionLog sessionLog() {
        return sessionLog;
    }

    public Path cwd() {
        return cwd;
    }

    public ToolRegistry registry() {
        return registry;
    }

    public ToolCallExecutor executor() {
        return executor;
    }

    public String approvalMode() {
        return approvalMode;
    }

    public long persistedSeq() {
        return persistedSeq;
    }

    public void persistedSeq(long persistedSeq) {
        this.persistedSeq = persistedSeq;
    }

    public Phase phase() {
        return phase;
    }

    /** 进入一轮对话；已在跑则返回 false，由调用方决定如何拒绝。 */
    public synchronized boolean tryEnterRunning() {
        if (phase == Phase.RUNNING) {
            return false;
        }
        phase = Phase.RUNNING;
        return true;
    }

    public synchronized void backToIdle() {
        phase = Phase.IDLE;
        runnerThread = null;
    }

    /** 绑定当前执行线程，便于取消时中断。 */
    public void bindRunnerThread(Thread thread) {
        this.runnerThread = thread;
    }

    /** 请求停止本轮：中断执行线程（若存在），并把状态放回 IDLE。 */
    public synchronized void requestCancel() {
        Thread thread = runnerThread;
        phase = Phase.IDLE;
        runnerThread = null;
        if (thread != null) {
            thread.interrupt();
        }
    }

    /**
     * 换工作目录。
     *
     * <p>为什么必须重建工具而不是只改一个字段：工具实例在构造时就<b>捕获了</b> cwd
     * （见 {@code FsReadTool} 的构造器），改 AgentRun 的 cwd 字段对已建好的工具毫无影响。
     * 这是个很容易忽略的坑——表现是「切了目录，文件还是写到老的里面」。</p>
     */
    public synchronized void rebind(Path newCwd, ToolRegistry newRegistry, ToolCallExecutor newExecutor) {
        this.cwd = Objects.requireNonNull(newCwd, "cwd");
        this.registry = newRegistry;
        this.executor = newExecutor;
    }

    public RuntimeApprovalGate approvalGate() {
        return approvalGate;
    }

    public void approvalGate(RuntimeApprovalGate gate) {
        this.approvalGate = gate;
    }

    /**
     * 应用请求里的审批模式。
     *
     * <p>模式本身存在 {@link MatrixRuntimeApprovalGate} 里，这里同步一份给调试/回放看。
     * 只对矩阵门禁有意义——allowAll 没有「模式」可言。</p>
     */
    public void configureApprovalMode(String mode) {
        this.approvalMode = mode;
        if (approvalGate instanceof MatrixRuntimeApprovalGate matrixGate) {
            matrixGate.setApprovalMode(ApprovalMode.from(mode));
        }
    }
}
