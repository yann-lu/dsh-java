package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.LlmAdapter;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.FinishReason;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.LlmErrorCodes;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.LlmFailure;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.InMemorySessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link AgentUseCase} 单元测试。
 * <p>
 * 覆盖收流模板对终态 Finish 的分流：Finish(Error) 不能被“空响应”分支吞掉，
 * 同时真正只有 [DONE] 的空流仍要给出“模型未返回任何内容”。
 */
class AgentUseCaseTest {

    private static final String ROUTING_FAILURE =
            "No adapter registered for provider 'not-exist'. Available providers: [deepseek]. "
                    + "Check providerCode in model settings.";

    /**
     * 用例 1：端口把路由失败编码成 Finish(Error) → 返回的 error 应是 LlmFailure 的人话，
     * 而不是误导性的“模型未返回任何内容”。
     */
    @Test
    void sendMessage_finishError_reportsLlmFailureInsteadOfEmptyContent() throws Exception {
        AgentUseCase useCase = useCaseWithPort(new FixedFinishPort(
                new FinishReason.Error(new LlmFailure(ROUTING_FAILURE, LlmErrorCodes.UNKNOWN))));

        AgentMessageResponseDTO response = useCase.sendMessage(request("not-exist"));

        assertEquals("模型调用失败：" + ROUTING_FAILURE, response.error());
        assertEquals(2, response.messages().size(), "用户消息和助手消息都应保留");
        assertEquals("", response.messages().get(1).get("content"), "路由失败时助手消息内容为空");
        System.out.println(response);
    }

    /**
     * 用例 2：正常结束但没有内容 → 仍然走空响应兜底，证明新增的 Finish(Error) 分支没有误伤 Stop。
     */
    @Test
    void sendMessage_stopWithoutContent_keepsEmptyResponseMessage() throws Exception {
        AgentUseCase useCase = useCaseWithPort(new FixedFinishPort(new FinishReason.Stop()));

        AgentMessageResponseDTO response = useCase.sendMessage(request("deepseek"));

        assertEquals("模型未返回任何内容", response.error());
        System.out.println(response);
    }

    /**
     * 用例 3：流式入口应把每个文本增量实时交给 deltaSink，同时照常写 AssistantChunk 事件，
     * 并返回与一次性对话一致的完整消息。
     */
    @Test
    void sendMessageStreaming_pushesEachDeltaAndRecordsChunkEvents() throws Exception {
        InMemorySessionEventStore store = new InMemorySessionEventStore();
        AgentUseCase useCase = useCaseWithPort(new ScriptedChunkPort(
                new StreamChunk.TextDelta(0, "你"),
                new StreamChunk.TextDelta(0, "好"),
                new StreamChunk.Finish(new FinishReason.Stop())), store);

        List<String> deltas = new ArrayList<>();
        List<String> reasoning = new ArrayList<>();
        AtomicInteger finishCalls = new AtomicInteger();
        AgentMessageResponseDTO response = useCase.sendMessageStreaming(
                request("deepseek"), deltas::add, reasoning::add, call -> { }, finishCalls::incrementAndGet);

        assertEquals(List.of("你", "好"), deltas, "每个正文增量都应按到达顺序推给 sink");
        assertEquals(List.of(), reasoning, "没有思考增量时 reasoning sink 不应被调用");
        assertNull(response.error());
        assertEquals("你好", response.messages().get(1).get("content"));

        List<SessionEvent> events = store.readAll(response.sessionId());
        assertEquals(SessionEventType.USER_MESSAGE, events.get(0).type());
        assertEquals(SessionEventType.TURN_START, events.get(1).type());
        assertEquals(2, events.stream()
                .filter(event -> event.type() == SessionEventType.ASSISTANT_CHUNK)
                .count(), "每个增量都应留下可回放的 chunk 事件");
        assertEquals(SessionEventType.TURN_END, events.get(events.size() - 1).type());
        assertEquals(1, finishCalls.get(), "finishSink 应在收流结束时调用一次");
    }

    /**
     * 用例 4：reasoning 与正文分两条 sink；事件 kind 对齐原版 text-delta / reasoning-delta。
     */
    @Test
    void sendMessageStreaming_splitsReasoningAndTextChannels() throws Exception {
        InMemorySessionEventStore store = new InMemorySessionEventStore();
        AgentUseCase useCase = useCaseWithPort(new ScriptedChunkPort(
                new StreamChunk.ReasoningDelta(0, "想"),
                new StreamChunk.TextDelta(1, "答"),
                new StreamChunk.Finish(new FinishReason.Stop())), store);

        List<String> deltas = new ArrayList<>();
        List<String> reasoning = new ArrayList<>();
        AtomicInteger finishCalls = new AtomicInteger();
        AgentMessageResponseDTO response = useCase.sendMessageStreaming(
                request("deepseek"), deltas::add, reasoning::add, call -> { }, finishCalls::incrementAndGet);

        assertEquals(List.of("答"), deltas);
        assertEquals(List.of("想"), reasoning);
        assertEquals(1, finishCalls.get(), "finishSink 应在收流结束时调用一次");
        assertEquals("答", response.messages().get(1).get("content"), "思考块不混入协议正文");

        List<String> kinds = store.readAll(response.sessionId()).stream()
                .filter(event -> event.type() == SessionEventType.ASSISTANT_CHUNK)
                .map(event -> ((SessionEvent.AssistantChunk) event).data().kind())
                .toList();
        assertEquals(List.of("reasoning-delta", "text-delta"), kinds);
    }

    /** 用例 5：模型级失败也要触发 finishSink，保证 finish 帧不会缺席。 */
    @Test
    void sendMessageStreaming_finishError_stillCallsFinishSink() throws Exception {
        AgentUseCase useCase = useCaseWithPort(new FixedFinishPort(
                new FinishReason.Error(new LlmFailure(ROUTING_FAILURE, LlmErrorCodes.UNKNOWN))));
        AtomicInteger finishCalls = new AtomicInteger();

        AgentMessageResponseDTO response = useCase.sendMessageStreaming(
                request("not-exist"), delta -> { }, reasoning -> { }, call -> { }, finishCalls::incrementAndGet);

        assertEquals(1, finishCalls.get());
        assertEquals("模型调用失败：" + ROUTING_FAILURE, response.error());
    }

    /** 构造一个不依赖 Spring 容器的用例实例：依赖构造器直传，配置字段用反射填。 */
    private static AgentUseCase useCaseWithPort(ILlmRuntimePort port) throws Exception {
        return useCaseWithPort(port, new InMemorySessionEventStore());
    }

    private static AgentUseCase useCaseWithPort(ILlmRuntimePort port, InMemorySessionEventStore store) throws Exception {
        AgentUseCase useCase = new AgentUseCase(port, store);
        setField(useCase, "baseUrl", "https://api.deepseek.com");
        setField(useCase, "apiKey", "test-api-key");
        setField(useCase, "defaultModel", "deepseek-v4.1-flash");
        setField(useCase, "defaultProvider", "deepseek");
        return useCase;
    }

    private static void setField(AgentUseCase useCase, String name, Object value) throws Exception {
        Field field = AgentUseCase.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(useCase, value);
    }

    private static AgentMessageRequestDTO request(String channelCode) {
        return new AgentMessageRequestDTO(
                "agent-1", channelCode, null, null, "你好", null, null, null, null);
    }

    /**
     * 按脚本依次投递 chunk、最后收尾的端口桩（正文/思考/终态都走这里）。
     */
    private static final class ScriptedChunkPort implements ILlmRuntimePort {

        private final List<StreamChunk> chunks;

        ScriptedChunkPort(StreamChunk... chunks) {
            this.chunks = List.of(chunks);
        }

        @Override
        public Flow.Publisher<StreamChunk> stream(GenerateOptions options) {
            return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {

                private final AtomicBoolean started = new AtomicBoolean();

                @Override
                public void request(long n) {
                    if (n <= 0 || !started.compareAndSet(false, true)) {
                        return;
                    }
                    for (StreamChunk chunk : chunks) {
                        subscriber.onNext(chunk);
                    }
                    subscriber.onComplete();
                }

                @Override
                public void cancel() {
                    started.set(true);
                }
            });
        }

        @Override
        public void registerAdapter(String provider, LlmAdapter adapter) {
        }

        @Override
        public void unregisterAdapter(String provider) {
        }

        @Override
        public List<LlmAdapter.LlmProviderInfo> listProviders() {
            return List.of();
        }

        @Override
        public List<LlmAdapter.LlmModelInfo> listModels(String provider) {
            return List.of();
        }

        @Override
        public LlmAdapter.LlmResolvedModelInfo resolveModel(String provider, String model) {
            throw new UnsupportedOperationException("not used in this test");
        }
    }

    /**
     * 只发布一个终态 Finish 的端口桩，模拟“路由失败 / 空流”两种收尾。
     */
    private static final class FixedFinishPort implements ILlmRuntimePort {

        private final FinishReason finishReason;

        FixedFinishPort(FinishReason finishReason) {
            this.finishReason = finishReason;
        }

        @Override
        public Flow.Publisher<StreamChunk> stream(GenerateOptions options) {
            StreamChunk.Finish finish = new StreamChunk.Finish(finishReason);
            return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {

                private final AtomicBoolean delivered = new AtomicBoolean();

                @Override
                public void request(long n) {
                    if (n <= 0 || !delivered.compareAndSet(false, true)) {
                        return;
                    }
                    subscriber.onNext(finish);
                    subscriber.onComplete();
                }

                @Override
                public void cancel() {
                    delivered.set(true);
                }
            });
        }

        @Override
        public void registerAdapter(String provider, LlmAdapter adapter) {
        }

        @Override
        public void unregisterAdapter(String provider) {
        }

        @Override
        public List<LlmAdapter.LlmProviderInfo> listProviders() {
            return List.of();
        }

        @Override
        public List<LlmAdapter.LlmModelInfo> listModels(String provider) {
            return List.of();
        }

        @Override
        public LlmAdapter.LlmResolvedModelInfo resolveModel(String provider, String model) {
            throw new UnsupportedOperationException("not used in this test");
        }
    }
}
