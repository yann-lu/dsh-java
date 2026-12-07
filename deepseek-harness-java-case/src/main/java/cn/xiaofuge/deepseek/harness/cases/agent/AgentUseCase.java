package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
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

/**
 * Agent 一次性对话用例（简化版）。
 *
 * <p>整个类就一个方法 {@link #sendMessage}，做五件事：</p>
 * <ol>
 *   <li>校验参数，组装一条 user Message</li>
 *   <li>开一条会话事件日志（SessionLog），把"用户说话 / 轮次开始"记进去</li>
 *   <li>调 LLM 端口拿流，边收边记 AssistantChunk 事件</li>
 *   <li>收尾：记完整消息 + 轮次结束，一次性落进事件账本</li>
 *   <li>把 Message 翻译成 DTO 返回</li>
 * </ol>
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

    public AgentMessageResponseDTO sendMessage(AgentMessageRequestDTO request) {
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

        // ── 3. 调模型，边收边记 ──────────────────────────────────────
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
                // 每个文本增量 = 一条 AssistantChunk 事件（这才是"打字过程"的可回放记录）
                if (item instanceof StreamChunk.TextDelta td && !td.text().isEmpty()) {
                    sessionLog.append(SessionEventFactory.assistantChunk(turn, step, td.text(), "text"));
                }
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
