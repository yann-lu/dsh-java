package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentToolCallEventResponseDTO;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.FinishReason;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.llm.service.BlockAssembler;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ContentBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.ISessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceOp;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TurnEndReason;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SurfaceProjector;
import io.micrometer.common.util.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Agent 对话用例（简化版）。
 *
 * <p>两个入口共用同一条收流流程，做五件事：</p>
 * <ol>
 *   <li>校验参数，组装一条 user Message</li>
 *   <li>开一条会话事件日志（SessionLog），把"用户说话 / 轮次开始"记进去</li>
 *   <li>调 LLM 端口拿流，边收边记 AssistantChunk 事件</li>
 *   <li>收尾：记完整消息 + 轮次结束，一次性落进事件账本</li>
 *   <li>把 Message 翻译成 DTO 返回</li>
 * </ol>
 * <p>{@link #sendMessage} 是阻塞版（sink 全为空操作）；
 * {@link #sendMessageStreaming} 把正文/思考增量实时交给调用方，用于 SSE 推送。</p>
 *
 * <p>简化说明：原版这一层是"策略树入口"（AgentMessageFactory → 四个 Node），
 * 这里退化成一个大方法——把"事件从哪来、到哪去"看明白，比看懂策略树更重要。
 * 第 05 站如果要做编排再拆不迟。</p>
 */
@Service
public class AgentUseCase {

    private static final Logger log = LoggerFactory.getLogger(AgentUseCase.class);

    @Value("${harness.llm.deepseek.default-provider:deepseek}")
    private String defaultProvider;
    @Value("${harness.llm.deepseek.base-url}")
    private String baseUrl;
    @Value("${harness.llm.deepseek.api-key}")
    private String apiKey;
    @Value("${harness.llm.deepseek.default-model:deepseek-v4.1-flash}")
    private String defaultModel;

    private final ILlmRuntimePort llmRuntimePort;
    private final ISessionEventStore sessionEventStore;

    /** 构造器注入：依赖一眼可见，也方便单测直接 new。 */
    public AgentUseCase(ILlmRuntimePort llmRuntimePort, ISessionEventStore sessionEventStore) {
        this.llmRuntimePort = llmRuntimePort;
        this.sessionEventStore = sessionEventStore;
    }

    /**
     * 一次性对话：等模型答完再返回（非流式）。
     * <p>与流式共用同一条收流流程，只是不关心中间增量，所以 sink 全给空操作。</p>
     */
    public AgentMessageResponseDTO sendMessage(AgentMessageRequestDTO request) {
        return sendMessageStreaming(request, delta -> { }, reasoning -> { }, toolCall -> { }, () -> { });
    }

    /**
     * 流式对话：模型增量到达时立刻交给 sink，同时照常记事件、拼完整消息。
     *
     * <p>sink 契约（与 trigger 层 SSE 帧一一对应）：</p>
     * <ul>
     *   <li>{@code deltaSink}：正文文本增量 → {@code chunk} 帧</li>
     *   <li>{@code reasoningSink}：思考过程增量 → {@code reasoning} 帧</li>
     *   <li>{@code toolCallSink}：工具卡片事件，第 04 站接工具循环时触发</li>
     *   <li>{@code finishSink}：本轮收流结束（含模型失败）、done 帧之前触发</li>
     * </ul>
     *
     * <p>注意：本方法仍然阻塞到模型流结束才返回——"流式"体现在 sink 的实时回调，
     * 而不是返回时机。调用方必须把它放到独立线程执行（见 AgentStreamApi）。</p>
     */
    public AgentMessageResponseDTO sendMessageStreaming(
            AgentMessageRequestDTO request,
            Consumer<String> deltaSink,
            Consumer<String> reasoningSink,
            Consumer<AgentToolCallEventResponseDTO> toolCallSink,
            Runnable finishSink) {
        // ── 1. 校验 + 组装用户消息 ────────────────────────────────────
        if (StringUtils.isBlank(request.agentId()) || StringUtils.isBlank(request.message())) {
            throw new IllegalArgumentException("agentId、message不能为空");
        }
        Message userMessage = Message.createUser(
                List.of(new TextBlock(request.message())),
                new MessageSource.UserResources());

        // ── 2. 开事件日志：本次请求的"录影带" ──────────────────────────
        // sessionId 暂时每次新生成；第 04 站会由 AgentRun 持有以支持会话复用
        String sessionId = UUID.randomUUID().toString();
        SessionLog sessionLog = new SessionLog(sessionId);
        long turn = 1, step = 1;

        sessionLog.append(SessionEventFactory.userMessage(turn, step, userMessage));  // 用户说了话
        sessionLog.append(SessionEventFactory.turnStart());                          // 一轮开始

        // ── 3. 调模型：边收边记，边把增量推给 sink ────────────────────
        var assembler = new BlockAssembler();
        var done = new CountDownLatch(1);
        var error = new AtomicReference<Throwable>();

        llmRuntimePort.stream(buildOptions(request, sessionId, userMessage)).subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(StreamChunk item) {
                assembler.push(item);
                // 文本增量：既是事件日志里的"打字过程"，也是 SSE 的实时正文
                if (item instanceof StreamChunk.TextDelta td && !td.text().isEmpty()) {
                    sessionLog.append(SessionEventFactory.assistantChunk(turn, step, td.text(), "text-delta"));
                    deltaSink.accept(td.text());
                } else if (item instanceof StreamChunk.ReasoningDelta rd && !rd.text().isEmpty()) {
                    // 思考过程单独走 reasoning 通道，不能混进正文气泡
                    sessionLog.append(SessionEventFactory.assistantChunk(turn, step, rd.text(), "reasoning-delta"));
                    reasoningSink.accept(rd.text());
                }
                // ToolCallDelta → toolCallSink：第 04 站拿到工具卡片 DTO 后再接
            }

            @Override
            public void onError(Throwable throwable) {
                error.set(throwable);
                done.countDown();
            }

            @Override
            public void onComplete() {
                done.countDown();
            }
        });
        awaitQuietly(done, error);

        // ── 4. 收尾：拼完整消息，判断成败 ─────────────────────────────
        Message assistantMessage = assembler.message(
                new MessageSource.ModelMessageSource(defaultProvider, defaultModel));
        String errorMessage = resolveError(error.get(), assembler, assistantMessage);

        sessionLog.append(SessionEventFactory.assistantMessage(turn, step, assistantMessage, assembler.usage()));
        sessionLog.append(SessionEventFactory.turnEnd(errorMessage == null
                ? new TurnEndReason.Completed()
                : new TurnEndReason.Error(errorMessage, "LLM_ERROR")));

        // 全量事件一次性落账（Stage 03 内存；第 07 站换 JDBC 表）
        sessionEventStore.appendBatch(sessionId, sessionLog.events());

        // 投影演示：事件流 → "界面该怎么变"。第 14 站前端就是消费这个产物
        List<SurfaceOp> ops = new SurfaceProjector().projectAll(sessionLog.events());
        log.info("session={} 事件数={} 渲染操作数={}", sessionId, sessionLog.size(), ops.size());

        // 增量全部推完再通知调用方收尾：finish 帧必须排在 done 帧之前
        finishSink.run();

        // ── 5. 领域对象 → 协议 DTO ───────────────────────────────────
        List<Map<String, Object>> messages = List.of(
                toMessageMap(userMessage), toMessageMap(assistantMessage));
        return new AgentMessageResponseDTO(request.agentId(), sessionId, "idle", messages, null, errorMessage);
    }

    // ══════════════════════ 下面都是小工具方法 ══════════════════════

    /**
     * 组装调用参数。GenerateOptions 有 14 个字段，集中在一处填，主流程才干净。
     */
    private GenerateOptions buildOptions(AgentMessageRequestDTO request, String sessionId, Message userMessage) {
        String provider = StringUtils.isNotBlank(request.channelCode()) ? request.channelCode() : defaultProvider;
        return new GenerateOptions(
                provider,           // provider：端口拿它去路由适配器
                defaultModel,       // model
                "medium",           // reasoningEffort
                List.of(userMessage), // messages：要发给模型的历史（现在只有一条用户消息）
                "user",             // system：暂时不用 system prompt
                null,               // tools：第 04 站才有
                1.0,                // temperature
                192,                // maxTokens
                null,               // stop
                sessionId,          // sessionId：透传给网关做追踪
                "",                 // purpose
                baseUrl,            // baseUrl：渠道地址（应进配置中心，第 09 站）
                apiKey,             // apiKey
                null);              // protocol：空 = openai 兼容
    }

    /** 等流结束；被中断就记进 error，统一走失败路径。 */
    private static void awaitQuietly(CountDownLatch done, AtomicReference<Throwable> error) {
        try {
            done.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            error.compareAndSet(null, e);
        }
    }

    /**
     * 判断这次调用到底成不成，返回 null 表示成功。
     * 三种失败：订阅层异常 → 流内 Finish(Error) → 空内容。
     */
    private static String resolveError(Throwable subscribeError, BlockAssembler assembler, Message assistantMessage) {
        if (subscribeError != null) {
            String msg = subscribeError.getMessage() != null
                    ? subscribeError.getMessage() : subscribeError.getClass().getSimpleName();
            return "调用模型失败：" + msg;
        }
        if (assembler.finish() instanceof FinishReason.Error failed) {
            return "模型调用失败：" + failed.failure().message();
        }
        if (assistantMessage.content().isEmpty()) {
            return "模型未返回任何内容";
        }
        return null;
    }

    /** 领域消息 → 前端协议 Map（只暴露 role + 纯文本）。 */
    private static Map<String, Object> toMessageMap(Message message) {
        StringBuilder text = new StringBuilder();
        for (ContentBlock block : message.content()) {
            if (block instanceof TextBlock textBlock) {
                text.append(textBlock.text());
            }
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("role", message.role());
        map.put("content", text.toString());
        return map;
    }
}
