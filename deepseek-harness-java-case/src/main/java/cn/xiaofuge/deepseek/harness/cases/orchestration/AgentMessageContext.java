package cn.xiaofuge.deepseek.harness.cases.orchestration;

import cn.xiaofuge.deepseek.harness.api.dto.AgentToolCallEventResponseDTO;
import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentRun;
import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.AgentIntent;

import java.io.Closeable;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * 管线上下文：一轮对话里各节点共享的可变状态，外加本轮的四条输出通道。
 *
 * <p><b>为什么需要它，而不是把 Agent 一路当参数传下去</b>：Resolve 创建了 Agent、
 * Intent 判出了意图，这两样 Collect 都要用。要么每个节点签名都加参数，要么放一个共享对象。
 * 后者省事，代价是<b>可变状态</b>——节点之间有了隐式耦合，谁都能改。
 * 所以这里刻意只放开最少字段，并且每个都注明「谁写、谁读」。</p>
 *
 * <p><b>sink 为什么挂在上下文上</b>：流式和非流式走同一条管线，区别只是 sink 有没有实体。
 * 非流式传 {@code NOOP}，节点里的代码一行都不用改。这是第 04 站那个「sink 全给空操作」
 * 做法的延续，只是从方法参数搬到了上下文。</p>
 *
 * <p>{@link #close()} 负责一件事：保证 {@code finishSink} 被调用过。它是 SSE 的收尾帧来源，
 * 缺了前端就永远等不到结束。用 {@link #finish()} 包一层，避免重复调用（重复会推两帧 finish）。</p>
 *
 * @author luyan
 */
public class AgentMessageContext implements Closeable {

    /** 各节点的输入：来自请求。 */
    private final String agentId;
    private final String userText;
    private final String requestedCwd;
    private final String requestedApprovalMode;
    private final String requestedChannelCode;

    /** Resolve 写入、后续节点读。 */
    private AgentRun agent;
    /** Intent 写入、Dispatch 读（决定加不加工具指令）。 */
    private AgentIntent intent;

    /** 本轮的输出通道；由工厂在构造时注入，节点只调不改。 */
    private final Consumer<String> deltaSink;
    private final Consumer<String> reasoningSink;
    private final Consumer<AgentToolCallEventResponseDTO> toolCallSink;
    private final Runnable finishSink;

    /** Dispatch 写入、Collect 读：本轮跑出来的完整轨迹。 */
    private cn.xiaofuge.deepseek.harness.domain.agent.service.run.ReactLoopAgent.TurnResult turnResult;

    /** Resolve 写入：本轮用的请求模板（渠道/模型/鉴权）。 */
    private cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions template;

    /** Dispatch 写入：本轮装配好的 system 提示词，便于 Collect / 调试读取。 */
    private String systemPrompt;

    private boolean finishCalled;

    public AgentMessageContext(String agentId, String userText, String requestedCwd,
                               String requestedApprovalMode, String requestedChannelCode,
                               Consumer<String> deltaSink,
                               Consumer<String> reasoningSink,
                               Consumer<AgentToolCallEventResponseDTO> toolCallSink,
                               Runnable finishSink) {
        this.agentId = agentId;
        this.userText = userText;
        this.requestedCwd = requestedCwd;
        this.requestedApprovalMode = requestedApprovalMode;
        this.requestedChannelCode = requestedChannelCode;
        // 空通道兜底：调用方传 null 不该让某个节点 NPE，那是最难查的一类 bug
        this.deltaSink = deltaSink != null ? deltaSink : text -> { };
        this.reasoningSink = reasoningSink != null ? reasoningSink : text -> { };
        this.toolCallSink = toolCallSink != null ? toolCallSink : event -> { };
        this.finishSink = finishSink != null ? finishSink : () -> { };
    }

    /** 非流式场景用的最简上下文：所有 sink 都是空操作。 */
    public static AgentMessageContext blocking(String agentId, String userText, String cwd) {
        return new AgentMessageContext(agentId, userText, cwd, null, null, null, null, null, null);
    }

    public String agentId() {
        return agentId;
    }

    public String userText() {
        return userText;
    }

    public String requestedCwd() {
        return requestedCwd;
    }

    public String requestedApprovalMode() {
        return requestedApprovalMode;
    }

    public String requestedChannelCode() {
        return requestedChannelCode;
    }

    public AgentRun agent() {
        return agent;
    }

    public void agent(AgentRun agent) {
        this.agent = agent;
    }

    public AgentIntent intent() {
        return intent;
    }

    public void intent(AgentIntent intent) {
        this.intent = intent;
    }

    public cn.xiaofuge.deepseek.harness.domain.agent.service.run.ReactLoopAgent.TurnResult turnResult() {
        return turnResult;
    }

    public void turnResult(cn.xiaofuge.deepseek.harness.domain.agent.service.run.ReactLoopAgent.TurnResult turnResult) {
        this.turnResult = turnResult;
    }

    public cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions template() {
        return template;
    }

    public void template(cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions template) {
        this.template = template;
    }

    public String systemPrompt() {
        return systemPrompt;
    }

    public void systemPrompt(String systemPrompt) {
        this.systemPrompt = systemPrompt;
    }

    public Consumer<String> deltaSink() {
        return deltaSink;
    }

    public Consumer<String> reasoningSink() {
        return reasoningSink;
    }

    public Consumer<AgentToolCallEventResponseDTO> toolCallSink() {
        return toolCallSink;
    }

    /**
     * 收尾。幂等——重复调用只生效一次，因为多推一帧 finish 会让前端把同一轮渲染两遍。
     */
    public void finish() {
        if (finishCalled) {
            return;
        }
        finishCalled = true;
        finishSink.run();
    }

    public boolean finishCalled() {
        return finishCalled;
    }

    /**
     * 管线在 finally 调用：无论如何都要收尾。
     *
     * <p>失败路径也 finish：前端要知道「流结束了，虽然出错了」，
     * 否则就是连接挂着不动、用户看着转圈。</p>
     */
    @Override
    public void close() {
        finish();
    }
}
