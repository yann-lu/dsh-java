package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentToolCallEventResponseDTO;
import cn.xiaofuge.deepseek.harness.cases.config.LlmRequestTemplateProvider;
import cn.xiaofuge.deepseek.harness.cases.orchestration.AbstractStrategyRouter;
import cn.xiaofuge.deepseek.harness.cases.orchestration.AgentMessageContext;
import cn.xiaofuge.deepseek.harness.cases.orchestration.StrategyHandler;
import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentRun;
import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.AgentIntent;
import cn.xiaofuge.deepseek.harness.domain.agent.service.ConversationHistory;
import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.agent.service.compaction.BasicCompactionEngine;
import cn.xiaofuge.deepseek.harness.domain.agent.service.compaction.ConversationSummarizer;
import cn.xiaofuge.deepseek.harness.domain.agent.service.run.ReactLoopAgent;
import cn.xiaofuge.deepseek.harness.domain.plan.service.PlanModeService;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolCallPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolResultPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolLifecycleListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * 节点三：把这一轮真正跑起来——记用户消息、装配提示词、驱动 ReAct 循环。
 *
 * <p>这是整条管线里唯一有「重活」的节点。它做四件事，顺序不能换：</p>
 * <ol>
 *   <li><b>抢占实例</b>：{@code tryEnterRunning} 原子地把 IDLE 改成 RUNNING。
 *       放在最前面，是为了在真正花钱调模型之前就把并发挡住。</li>
 *   <li><b>写账本</b>：userMessage + turnStart。必须先写，否则循环里的事件没有轮次归属。</li>
 *   <li><b>重建历史</b>：把之前所有轮次的对话投影成 Message 列表，接上这一条用户消息。</li>
 *   <li><b>装配提示词 + 驱动循环</b>：system 由 cwd 和本轮意图决定，循环负责 Tool Use。</li>
 * </ol>
 *
 * <p><b>它仍然返回 null</b>。跑完不等于「有结果」：结果要经过 Collect 才能变成 DTO。
 * 把「跑」和「收」分开的好处是——第 08 站做异步任务时，跑在后台线程、收在轮询接口，
 * 中间这一层不用改。</p>
 *
 * <p><b>finally 里必须 {@code backToIdle}</b>。忘了这一步，Agent 就永久卡在 RUNNING，
 * 下一次请求直接被告知「正在执行上一轮」——而且重启进程才能恢复。这是本条管线里
 * 后果最严重的一处疏漏。</p>
 *
 * @author luyan
 */
public class AgentDispatchNode extends AbstractStrategyRouter<AgentMessageRequestDTO, AgentMessageContext,
        AgentMessageResponseDTO> {

    private static final Logger log = LoggerFactory.getLogger(AgentDispatchNode.class);

    private final ReactLoopAgent reactLoopAgent;
    private final SystemPromptAssembler promptAssembler;
    private final ConversationHistory history;
    private final LlmRequestTemplateProvider templateProvider;
    private final BasicCompactionEngine compactionEngine;
    private final ConversationSummarizer summarizer;
    private final PlanModeService planModeService;

    public AgentDispatchNode(ReactLoopAgent reactLoopAgent,
                             SystemPromptAssembler promptAssembler,
                             ConversationHistory history,
                             LlmRequestTemplateProvider templateProvider,
                             StrategyHandler<AgentMessageRequestDTO, AgentMessageContext,
                                     AgentMessageResponseDTO> next) {
        this(reactLoopAgent, promptAssembler, history, templateProvider, null, null, next);
    }

    public AgentDispatchNode(ReactLoopAgent reactLoopAgent,
                             SystemPromptAssembler promptAssembler,
                             ConversationHistory history,
                             LlmRequestTemplateProvider templateProvider,
                             BasicCompactionEngine compactionEngine,
                             ConversationSummarizer summarizer,
                             StrategyHandler<AgentMessageRequestDTO, AgentMessageContext,
                                     AgentMessageResponseDTO> next) {
        this(reactLoopAgent, promptAssembler, history, templateProvider, compactionEngine, summarizer, null, next);
    }

    public AgentDispatchNode(ReactLoopAgent reactLoopAgent,
                             SystemPromptAssembler promptAssembler,
                             ConversationHistory history,
                             LlmRequestTemplateProvider templateProvider,
                             BasicCompactionEngine compactionEngine,
                             ConversationSummarizer summarizer,
                             PlanModeService planModeService,
                             StrategyHandler<AgentMessageRequestDTO, AgentMessageContext,
                                     AgentMessageResponseDTO> next) {
        super(next);
        this.reactLoopAgent = reactLoopAgent;
        this.promptAssembler = promptAssembler;
        this.history = history;
        this.templateProvider = templateProvider;
        this.compactionEngine = compactionEngine;
        this.summarizer = summarizer;
        this.planModeService = planModeService;
    }

    @Override
    protected AgentMessageResponseDTO doApply(AgentMessageRequestDTO request, AgentMessageContext context) {
        AgentRun agent = context.agent();
        if (agent == null) {
            throw new IllegalStateException("Dispatch 拿不到 Agent 实例，Resolve 节点未执行？");
        }
        if (!agent.tryEnterRunning()) {
            throw new IllegalStateException("Agent " + agent.agentId() + " 状态不是 IDLE，拒绝并发执行");
        }
        agent.bindRunnerThread(Thread.currentThread());

        SessionLog session = agent.sessionLog();
        try {
            // ── 1. 记用户消息 + 轮次开始（先算出来，压缩后再写）─────────
            long turn = ReactLoopAgent.nextTurn(session);
            Message userMessage = Message.createUser(
                    List.of(new TextBlock(context.userText())),
                    new MessageSource.UserResources());

            // ── 2. 重建历史：之前几轮的对话 ────────────────────────────
            // 用 rebuildCompletedTurns 而不是 rebuild：如果上一轮崩在半路，
            // 账本尾部会残留「有 tool_call 但没有 tool 结果」的残缺消息，
            // 发给模型会被供应商 400 拒掉。截到最后一个完整 turnEnd 才自洽。
            List<Message> conversation = new ArrayList<>(history.rebuildCompletedTurns(session));

            // ── 3. 上下文压缩：超过阈值就把前 3/4 换成一条摘要事件 ────
            // 必须在写本轮 userMessage 之前做：摘要事件要落在「上一轮结束之后、
            // 本轮开始之前」，下一轮重建历史时才能把它算进完整轮次里。
            conversation = compactIfNeeded(session, conversation);

            session.append(SessionEventFactory.userMessage(turn, 1, userMessage));
            session.append(SessionEventFactory.turnStart());
            conversation.add(userMessage);

            // ── 4. 装配提示词：身份 + cwd + 本轮意图 ────────────────────
            AgentIntent intent = context.intent() != null ? context.intent() : AgentIntent.CHAT;
            String systemPrompt = promptAssembler.assemble(agent, intent);
            if (planModeService != null) {
                String planInstruction = planModeService.promptInstruction(session);
                if (planInstruction != null && !planInstruction.isBlank()) {
                    systemPrompt = systemPrompt + "\n\n" + planInstruction;
                }
            }
            context.systemPrompt(systemPrompt);
            log.info("[Dispatch] agentId={} turn={} 历史 {} 条 + 本轮 1 条，意图={}",
                    agent.agentId(), turn, conversation.size() - 1, intent);

            // ── 5. 驱动 ReAct 循环 ────────────────────────────────────
            GenerateOptions template = templateProvider.templateFor(request, agent.sessionId());
            context.template(template);

            ReactLoopAgent.TurnResult result = reactLoopAgent.run(
                    template,
                    systemPrompt,
                    conversation,
                    session,
                    agent.registry(),
                    agent.executor(),
                    context.deltaSink(),
                    context.reasoningSink(),
                    toolEventSink(context));

            context.turnResult(result);
            log.info("[Dispatch] agentId={} turn={} 结束 steps={} error={}",
                    agent.agentId(), turn, result.steps(), result.error());
            return null;
        } finally {
            // 无论成功、失败还是抛出，都必须放开实例，否则这个 agentId 永久卡死
            agent.backToIdle();
        }
    }

    /**
     * 需要就把历史的前 3/4 压成摘要事件。
     *
     * <p>压缩是<b>优化</b>不是正确性的一环：摘要器失败/超时都只跳过本轮，
     * 会话照常继续（历史大一点而已）。所以这里吞掉异常并降级，不往上抛。</p>
     *
     * <p>返回值是「压缩后的这段历史」：摘要消息 + 保留的最近 1/4。
     * 不能靠重建事件账本来拿这个结果——刚写的压缩事件在当前轮的 TurnEnd 之前，
     * {@code rebuildCompletedTurns} 还看不到它。</p>
     */
    private List<Message> compactIfNeeded(SessionLog session, List<Message> conversation) {
        if (compactionEngine == null || summarizer == null || !compactionEngine.shouldCompact(conversation)) {
            return conversation;
        }
        List<Message> old = compactionEngine.oldMessages(conversation);
        long coversThrough = compactionEngine.coversThroughSeq(history.projectedSeqs(session), old.size());
        if (old.isEmpty() || coversThrough <= 0) {
            return conversation;
        }
        try {
            String summary = summarizer.summarize(compactionEngine.transcript(old));
            if (summary == null || summary.isBlank()) {
                return conversation;
            }
            session.append(SessionEventFactory.compaction(summary, coversThrough));

            List<Message> compacted = new ArrayList<>();
            compacted.add(ConversationHistory.summaryMessage(summary, coversThrough));
            compacted.addAll(conversation.subList(old.size(), conversation.size()));
            log.info("[Dispatch] 压缩 {} 条历史为摘要（coversThroughSeq={}，保留 {} 条）",
                    old.size(), coversThrough, conversation.size() - old.size());
            return compacted;
        } catch (RuntimeException e) {
            log.warn("[Dispatch] 上下文压缩失败，本轮跳过：{}", e.getMessage());
            return conversation;
        }
    }

    /**
     * 工具生命周期 → 前端协议事件。
     *
     * <p>为什么用匿名类而不是 lambda：它有两个方法（call / result），不是一个函数式接口。
     * 为什么不塞进 context 让 Collect 也拿到：工具卡片是<b>实时</b>体验（用户要立刻看到
     * 「正在跑某命令」），而 Collect 是收尾才执行，两者时机完全不同。</p>
     */
    private static ToolLifecycleListener toolEventSink(AgentMessageContext context) {
        return new ToolLifecycleListener() {
            @Override
            public void onCall(ToolCallPayload payload) {
                context.toolCallSink().accept(new AgentToolCallEventResponseDTO(
                        payload.callId(), payload.name(), payload.arguments(),
                        "running", "call", null, null));
            }

            /**
             * 审批挂起的显式信号（第 06 站）。
             *
             * <p>为什么单独一帧而不是复用 running：前端要能区分「命令在跑」和「在等人」，
             * 后者要弹审批对话框。同一个 status 会让 UI 无法判断该展示转圈还是按钮。</p>
             */
            @Override
            public void onApprovalRequired(ToolCallPayload payload) {
                context.toolCallSink().accept(new AgentToolCallEventResponseDTO(
                        payload.callId(), payload.name(), payload.arguments(),
                        "requires_approval", "call", null, null));
            }

            @Override
            public void onResult(ToolResultPayload payload) {
                context.toolCallSink().accept(new AgentToolCallEventResponseDTO(
                        payload.callId(), payload.name(), null,
                        payload.error() ? "error" : "success", "result",
                        payload.content(), payload.durationMs()));
            }
        };
    }
}
