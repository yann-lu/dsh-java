package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentToolCallEventResponseDTO;
import cn.xiaofuge.deepseek.harness.cases.config.LlmRequestTemplateProvider;
import cn.xiaofuge.deepseek.harness.cases.orchestration.AgentMessageContext;
import cn.xiaofuge.deepseek.harness.cases.orchestration.CasePipeline;
import cn.xiaofuge.deepseek.harness.cases.orchestration.StrategyHandler;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentIntentClassifier;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentRunRegistry;
import cn.xiaofuge.deepseek.harness.domain.agent.service.ConversationHistory;
import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.agent.service.compaction.BasicCompactionEngine;
import cn.xiaofuge.deepseek.harness.domain.agent.service.compaction.ConversationSummarizer;
import cn.xiaofuge.deepseek.harness.domain.agent.service.run.ReactLoopAgent;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.plan.service.PlanModeService;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.ISessionEventStore;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;

/**
 * 对话策略树的组装点：把四个节点接成一条管线，两种形态（阻塞 / 流式）共用同一套节点。
 *
 * <p><b>为什么要有这个类</b>：接线是「常量知识」——谁接谁、谁是终点，不会随请求变化。
 * 把它散在用例里，每次调用都要重新拼一遍链（还容易接错）。集中在一处，
 * 读代码的人一眼能看出整条流程；将来插一个「审批前置节点」，也只需要改这里一行。</p>
 *
 * <p><b>两种形态为什么共用节点</b>：流式与非流式的差别只在 sink 有没有实体。
 * 如果为流式单独写一套节点，任何流程改动都得改两遍——这是第 03/04 站特意打通的地方，
 * 这里继续沿用：节点只认 {@link AgentMessageContext} 里的 sink，
 * 阻塞形态传空实现，代码路径完全相同。</p>
 *
 * <p>节点顺序有意义，不能调换：</p>
 * <pre>
 * Resolve  → 拿到/创建 Agent 实例（后面每一步都要用）
 * Intent   → 判意图（Dispatch 装配提示词要用）
 * Dispatch → 跑 ReAct，写本轮轨迹
 * Collect  → 投影成 DTO，落库
 * </pre>
 *
 * @author luyan
 */
@Component
public class AgentMessageFactory {

    private final AgentRunRegistry agentRegistry;
    private final ISessionEventStore sessionEventStore;
    private final ILlmRuntimePort llmRuntimePort;
    private final LlmRequestTemplateProvider templateProvider;
    private final SystemPromptAssembler promptAssembler;
    private final AgentIntentClassifier intentClassifier;
    private final ConversationHistory conversationHistory;
    private final BasicCompactionEngine compactionEngine;
    private final ConversationSummarizer summarizer;
    private final PlanModeService planModeService;

    /** 兼容旧调用方（单测）：不压缩。 */
    public AgentMessageFactory(AgentRunRegistry agentRegistry,
                               ISessionEventStore sessionEventStore,
                               ILlmRuntimePort llmRuntimePort,
                               LlmRequestTemplateProvider templateProvider,
                               SystemPromptAssembler promptAssembler,
                               AgentIntentClassifier intentClassifier,
                               ConversationHistory conversationHistory) {
        this(agentRegistry, sessionEventStore, llmRuntimePort, templateProvider, promptAssembler,
                intentClassifier, conversationHistory, null, null, null);
    }

    public AgentMessageFactory(AgentRunRegistry agentRegistry,
                               ISessionEventStore sessionEventStore,
                               ILlmRuntimePort llmRuntimePort,
                               LlmRequestTemplateProvider templateProvider,
                               SystemPromptAssembler promptAssembler,
                               AgentIntentClassifier intentClassifier,
                               ConversationHistory conversationHistory,
                               BasicCompactionEngine compactionEngine,
                               ConversationSummarizer summarizer) {
        this(agentRegistry, sessionEventStore, llmRuntimePort, templateProvider, promptAssembler,
                intentClassifier, conversationHistory, compactionEngine, summarizer, null);
    }

    /** Spring 用这个构造器（有多个构造器时必须显式标注，否则容器找不到无参构造）。 */
    @org.springframework.beans.factory.annotation.Autowired
    public AgentMessageFactory(AgentRunRegistry agentRegistry,
                               ISessionEventStore sessionEventStore,
                               ILlmRuntimePort llmRuntimePort,
                               LlmRequestTemplateProvider templateProvider,
                               SystemPromptAssembler promptAssembler,
                               AgentIntentClassifier intentClassifier,
                               ConversationHistory conversationHistory,
                               BasicCompactionEngine compactionEngine,
                               ConversationSummarizer summarizer,
                               PlanModeService planModeService) {
        this.agentRegistry = agentRegistry;
        this.sessionEventStore = sessionEventStore;
        this.llmRuntimePort = llmRuntimePort;
        this.templateProvider = templateProvider;
        this.promptAssembler = promptAssembler;
        this.intentClassifier = intentClassifier;
        this.conversationHistory = conversationHistory;
        this.compactionEngine = compactionEngine;
        this.summarizer = summarizer;
        this.planModeService = planModeService;
    }

    /** 阻塞形态：所有 sink 都是空操作。 */
    public CasePipeline<AgentMessageRequestDTO, AgentMessageContext, AgentMessageResponseDTO> pipeline() {
        return CasePipeline.of("agent-message", chain(new ReactLoopAgent(llmRuntimePort)),
                request -> AgentMessageContext.blocking(request.agentId(), request.message(), request.cwd()));
    }

    /**
     * 流式形态：把四条 sink 绑进上下文。
     *
     * <p>sink 是<b>每条流各自一份</b>的：同一个 Agent 的两次流式请求必须各有各的 sink，
     * 共用一个就是把两段输出串到一起。所以这里是工厂方法而不是字段。</p>
     */
    public CasePipeline<AgentMessageRequestDTO, AgentMessageContext, AgentMessageResponseDTO> streamingPipeline(
            Consumer<String> deltaSink,
            Consumer<String> reasoningSink,
            Consumer<AgentToolCallEventResponseDTO> toolCallSink,
            Runnable finishSink) {
        return CasePipeline.of("agent-message-stream", chain(new ReactLoopAgent(llmRuntimePort)),
                request -> new AgentMessageContext(
                        request.agentId(), request.message(), request.cwd(),
                        request.approvalMode(), request.channelCode(),
                        deltaSink, reasoningSink, toolCallSink, finishSink));
    }

    /**
     * 接线：从尾往头接。
     *
     * <p>反向构造看着别扭，但它是唯一不需要「先 new 一个再 setNext」的顺序——
     * 节点一旦创建就不可变，不存在「接了一半的链」这种中间状态。</p>
     */
    private StrategyHandler<AgentMessageRequestDTO, AgentMessageContext, AgentMessageResponseDTO> chain(
            ReactLoopAgent reactLoopAgent) {
        StrategyHandler<AgentMessageRequestDTO, AgentMessageContext, AgentMessageResponseDTO> collect =
                new AgentCollectNode(sessionEventStore);
        StrategyHandler<AgentMessageRequestDTO, AgentMessageContext, AgentMessageResponseDTO> dispatch =
                new AgentDispatchNode(reactLoopAgent, promptAssembler, conversationHistory,
                        templateProvider, compactionEngine, summarizer, planModeService, collect);
        StrategyHandler<AgentMessageRequestDTO, AgentMessageContext, AgentMessageResponseDTO> intent =
                new AgentIntentNode(new ModelIntentClassifier(intentClassifier, llmRuntimePort, templateProvider),
                        conversationHistory, dispatch);
        return new AgentResolveNode(agentRegistry, sessionEventStore, intent);
    }
}
