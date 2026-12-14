package cn.xiaofuge.deepseek.harness.trigger.service.stream;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentToolCallEventResponseDTO;
import cn.xiaofuge.deepseek.harness.api.stream.IAgentStreamApi;
import cn.xiaofuge.deepseek.harness.cases.agent.AgentUseCase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * SSE 协议适配层：把用例的 sink 回调翻译成浏览器可解析的 SSE 帧。
 *
 * <p>帧序列：{@code meta} → {@code chunk} / {@code reasoning}(多次) →
 * {@code finish} → {@code done}；任一环节异常则推 {@code error} 后关闭。</p>
 *
 * <p>两个容易踩的坑，这里集中处理：</p>
 * <ul>
 *   <li><b>超时</b>：Agent 单轮可能远超 5 分钟，所以 {@link SseEmitter} 用 0（不限时），
 *       靠 15s 的 {@code :keepalive} comment 保活，避免前端空闲看门狗误判。</li>
 *   <li><b>合批</b>：逐 token 发帧会让前端逐帧重渲染，增量先进 {@link DeltaBatch}，
 *       60ms 窗口或收尾时才真正写网络。</li>
 * </ul>
 */
@Service
public class AgentStreamApi implements IAgentStreamApi {

    private static final Logger log = LoggerFactory.getLogger(AgentStreamApi.class);

    /** 0 = 不限超时：长推理/长工具执行期间流可能很久没有业务帧。 */
    private static final long SSE_TIMEOUT_MS = 0L;
    /** SSE comment 心跳周期：15s 内有任意字节到达即可重置前端空闲计时。 */
    private static final long HEARTBEAT_INTERVAL_MS = 15_000L;

    private final AgentUseCase agentUseCase;
    private final ObjectMapper objectMapper;
    private final ExecutorService streamExecutor;
    private final ScheduledExecutorService heartbeatExecutor;

    public AgentStreamApi(AgentUseCase agentUseCase, ObjectMapper objectMapper) {
        this.agentUseCase = agentUseCase;
        this.objectMapper = objectMapper;
        // 每条流占一个工作线程直到本轮结束；用缓存池让并发数随负载伸缩，
        // 不会像固定大小线程池那样在"多对话 + 客户端已断开但服务端还在跑"时耗尽。
        this.streamExecutor = Executors.newCachedThreadPool(runnable -> daemon("sse-stream-worker", runnable));
        this.heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(
                runnable -> daemon("sse-heartbeat", runnable));
    }

    /**
     * 建立 SSE 连接并异步开跑。方法本身立即返回 emitter，业务在独立线程里执行。
     */
    @Override
    public SseEmitter sendMessageStreaming(AgentMessageRequestDTO request) {
        log.info("[SSE] 收到流式请求 agentId={} channel={}", request.agentId(), request.channelCode());

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        AtomicBoolean closed = new AtomicBoolean(false);
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(emitter::complete);
        emitter.onError(error -> closed.set(true));

        streamExecutor.execute(() -> emitAgentStream(request, emitter, closed));
        return emitter;
    }

    /** 工作线程主体：先生命心跳，再调用例收流，最后补 done 或 error。 */
    private void emitAgentStream(AgentMessageRequestDTO request, SseEmitter emitter, AtomicBoolean closed) {
        AtomicInteger chunkIndex = new AtomicInteger();
        DeltaBatch textBatch = new DeltaBatch(
                content -> sendEvent(emitter, closed, "chunk", chunkFrame(chunkIndex, content)));
        DeltaBatch reasoningBatch = new DeltaBatch(
                content -> sendEvent(emitter, closed, "reasoning", contentFrame(content)));

        ScheduledFuture<?> heartbeat = startHeartbeat(emitter, closed);
        try {
            sendEvent(emitter, closed, "meta", metaFrame(request));

            // finishSink 在用例内部、所有增量之后被调用：先冲刷合批，再发 finish 帧。
            Runnable finishSink = () -> {
                textBatch.flush();
                reasoningBatch.flush();
                sendEvent(emitter, closed, "finish", Map.of());
            };

            AgentMessageResponseDTO response = agentUseCase.sendMessageStreaming(
                    request,
                    textBatch::accept,
                    reasoningBatch::accept,
                    toolCall -> sendToolFrame(emitter, closed, textBatch, reasoningBatch, toolCall),
                    finishSink);

            textBatch.flush();
            reasoningBatch.flush();
            sendDone(emitter, closed, response, chunkIndex.get());
        } catch (Exception exception) {
            textBatch.flush();
            reasoningBatch.flush();
            sendError(emitter, closed, exception);
        } finally {
            heartbeat.cancel(false);
        }
    }

    /** 15s 推一个 SSE comment；发失败（客户端已断开）就标记关闭，让业务路径自行收尾。 */
    private ScheduledFuture<?> startHeartbeat(SseEmitter emitter, AtomicBoolean closed) {
        return heartbeatExecutor.scheduleAtFixedRate(() -> {
            if (closed.get()) {
                return;
            }
            try {
                emitter.send(SseEmitter.event().comment("keepalive"));
            } catch (Exception exception) {
                closed.set(true);
            }
        }, HEARTBEAT_INTERVAL_MS, HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    /**
     * 工具卡片帧：调用开始推 {@code step_break}，执行结束推 {@code tool_result}。
     *
     * <p>发之前先冲掉文本合批，否则“工具已开始”的卡片会排在前面还没发出去的正文之前，
     * 时间线上看起来像是工具先于模型说话发生了。</p>
     */
    private void sendToolFrame(SseEmitter emitter, AtomicBoolean closed,
                               DeltaBatch textBatch, DeltaBatch reasoningBatch,
                               AgentToolCallEventResponseDTO event) {
        textBatch.flush();
        reasoningBatch.flush();
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("callId", event.callId());
        frame.put("toolName", event.toolName());
        if (event.arguments() != null) {
            frame.put("arguments", event.arguments());
        }
        frame.put("status", event.status());
        if (event.phase() != null) {
            frame.put("phase", event.phase());
        }
        if (event.result() != null) {
            frame.put("result", event.result());
        }
        if (event.durationMs() != null) {
            frame.put("durationMs", event.durationMs());
        }
        // phase=call → step_break（一步被工具打断）；phase=result → tool_result（工具交了答案）
        String eventName = "result".equals(event.phase()) ? "tool_result" : "step_break";
        sendEvent(emitter, closed, eventName, frame);
    }

    private Map<String, Object> metaFrame(AgentMessageRequestDTO request) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("agentId", request.agentId());
        return meta;
    }

    private Map<String, Object> chunkFrame(AtomicInteger chunkIndex, String content) {
        Map<String, Object> chunk = new LinkedHashMap<>();
        chunk.put("content", content);
        chunk.put("index", chunkIndex.getAndIncrement());
        return chunk;
    }

    private Map<String, Object> contentFrame(String content) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("content", content);
        return frame;
    }

    /**
     * done 帧带完整本轮消息，供前端与增量渲染结果对账兜底。
     * 回合异常时仍推 done，但携带 error——保留已收到的内容，同时提示失败。
     */
    private void sendDone(SseEmitter emitter, AtomicBoolean closed,
                          AgentMessageResponseDTO response, int totalChunks) {
        if (closed.get()) {
            return;
        }
        Map<String, Object> done = new LinkedHashMap<>();
        done.put("agentId", response.agentId());
        done.put("sessionId", response.sessionId());
        done.put("status", response.status());
        done.put("messages", response.messages());
        done.put("messageCount", response.messages().size());
        done.put("totalChunks", totalChunks);
        if (response.artifacts() != null && !response.artifacts().isEmpty()) {
            done.put("artifacts", response.artifacts());
        }
        if (response.error() != null && !response.error().isBlank()) {
            done.put("error", response.error());
            log.warn("[SSE] 回合异常收口 agentId={} sessionId={} error={}",
                    response.agentId(), response.sessionId(), response.error());
        }
        log.info("[SSE] 推送 done agentId={} sessionId={} chunks={}",
                response.agentId(), response.sessionId(), totalChunks);
        sendEvent(emitter, closed, "done", done);
        emitter.complete();
    }

    private void sendError(SseEmitter emitter, AtomicBoolean closed, Exception exception) {
        log.error("[SSE] 流式处理异常：{}", exception.getMessage(), exception);
        if (closed.get()) {
            emitter.complete();
            return;
        }
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("error", exception.getClass().getSimpleName());
        error.put("message", exception.getMessage());
        sendEvent(emitter, closed, "error", error);
        emitter.completeWithError(exception);
    }

    /** 统一的单帧发送：序列化 → 发送；失败只标记关闭，不在这里中断业务。 */
    private void sendEvent(SseEmitter emitter, AtomicBoolean closed, String name, Object data) {
        if (closed.get()) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(name).data(objectMapper.writeValueAsString(data)));
        } catch (Exception exception) {
            closed.set(true);
            log.warn("[SSE] 推送 {} 帧失败（emitter 已关闭）：{}", name, exception.getMessage());
        }
    }

    private static Thread daemon(String name, Runnable runnable) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }
}
