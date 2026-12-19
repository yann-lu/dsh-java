package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentIntentClassifier;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentRunRegistry;
import cn.xiaofuge.deepseek.harness.domain.agent.service.ConversationHistory;
import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.LlmAdapter;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.FinishReason;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.InMemorySessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第 05 站的核心验收：管线跑通 + 跨轮复用。
 *
 * <p>三件事必须成立，否则「多轮对话」就是假的：</p>
 * <ol>
 *   <li>同一个 agentId 的第二次请求，返回<b>同一个 sessionId</b>——实例被复用了。</li>
 *   <li>第二次请求发给模型的 messages 里，能<b>看到第一轮的问答</b>——历史被重建了。</li>
 *   <li>四个节点都被执行到（日志/trace 可验证），而不是短路在某一步。</li>
 * </ol>
 *
 * <p>还有一个容易漏的负向用例：<b>同一 agentId 并发第二次请求必须被拒绝</b>。
 * 如果不拒绝，两条流会争同一个 sink 字段，输出互相覆盖——症状是「回复少了一半」，
 * 极难复现也极难定位。</p>
 */
class AgentMessagePipelineTest {

    @Test
    void secondMessageReusesSameSessionAndSeesFirstTurn(@TempDir Path cwd) {
        RecordingPort port = new RecordingPort("第一答", "第二答");
        InMemorySessionEventStore store = new InMemorySessionEventStore();
        AgentUseCase useCase = newUseCase(port, store);

        AgentMessageResponseDTO first = useCase.sendMessage(request("a-1", "第一句", cwd));
        AgentMessageResponseDTO second = useCase.sendMessage(request("a-1", "第二句", cwd));

        assertNull(first.error());
        assertNull(second.error());
        assertEquals(first.sessionId(), second.sessionId(),
                "同一个 agentId 必须复用同一个会话（否则多轮对话不成立）");

        // 第二次请求发给模型的消息里必须有第一轮的内容
        List<GenerateOptions> seen = port.seen;
        assertEquals(2, seen.size());
        List<String> secondHistory = textsOf(seen.get(1).messages());
        assertTrue(secondHistory.contains("第一句"), "第二轮必须带上第一轮的用户消息：" + secondHistory);
        assertTrue(secondHistory.contains("第一答"), "第二轮必须带上第一轮的助手回复：" + secondHistory);
        assertTrue(secondHistory.contains("第二句"), "当然也要带上本轮消息");
    }

    @Test
    void differentAgentIdsGetSeparateSessions(@TempDir Path cwd) {
        RecordingPort port = new RecordingPort("答A", "答B");
        AgentUseCase useCase = newUseCase(port, new InMemorySessionEventStore());

        AgentMessageResponseDTO a = useCase.sendMessage(request("agent-a", "你好", cwd));
        AgentMessageResponseDTO b = useCase.sendMessage(request("agent-b", "你好", cwd));

        assertNotEquals(a.sessionId(), b.sessionId(), "不同 agentId 必须是不同会话");

        // B 的首轮请求里不该出现 A 的内容
        List<String> bHistory = textsOf(port.seen.get(1).messages());
        assertTrue(!bHistory.contains("答A"), "不同 Agent 的上下文必须隔离：" + bHistory);
    }

    @Test
    void systemPromptCarriesCwdAndIntentInstruction(@TempDir Path cwd) {
        RecordingPort port = new RecordingPort("答");
        AgentUseCase useCase = newUseCase(port, new InMemorySessionEventStore());

        useCase.sendMessage(request("a-sys", "帮我改一下这个类", cwd));

        String system = port.seen.get(0).system();
        assertNotNull(system);
        assertTrue(system.contains(cwd.toAbsolutePath().toString()),
                "提示词必须告诉模型当前工作目录，否则它会猜路径");
        assertTrue(system.contains("本轮要求") && system.contains("工具"),
                "任务类消息要注入「先用工具」的指令：" + system);
    }

    @Test
    void chatMessageDoesNotInjectToolInstruction(@TempDir Path cwd) {
        RecordingPort port = new RecordingPort("你好呀");
        AgentUseCase useCase = newUseCase(port, new InMemorySessionEventStore());

        useCase.sendMessage(request("a-chat", "你好", cwd));

        String system = port.seen.get(0).system();
        assertTrue(system.contains("不要主动调用工具"),
                "寒暄要反向约束，否则模型会去翻目录：" + system);
    }

    @Test
    void eventsArePersistedIncrementally_notRewrittenEveryTurn(@TempDir Path cwd) {
        RecordingPort port = new RecordingPort("一答", "二答");
        InMemorySessionEventStore store = new InMemorySessionEventStore();
        AgentUseCase useCase = newUseCase(port, store);

        AgentMessageResponseDTO first = useCase.sendMessage(request("a-inc", "第一句", cwd));
        int afterFirst = store.readAll(first.sessionId()).size();
        assertTrue(afterFirst > 0);

        useCase.sendMessage(request("a-inc", "第二句", cwd));
        List<SessionEvent> all = store.readAll(first.sessionId());

        // seq 必须唯一且连续递增：若整本账重写，这里会出现重复 seq
        List<Long> seqs = all.stream().map(SessionEvent::seq).toList();
        assertEquals(seqs.size(), seqs.stream().distinct().count(),
                "落库不能出现重复 seq（说明整本账被重写了）：" + seqs);
        assertTrue(all.size() > afterFirst, "第二轮应追加新事件");
    }

    // ── 测试脚手架 ───────────────────────────────────────────────

    private static AgentUseCase newUseCase(ILlmRuntimePort port, InMemorySessionEventStore store) {
        AgentMessageFactory factory = new AgentMessageFactory(
                new AgentRunRegistry(),
                store,
                port,
                cn.xiaofuge.deepseek.harness.cases.config.LlmRequestTemplateProvider
                        .forTest("http://localhost/v1", "key", "mock-model"),
                new SystemPromptAssembler(),
                new AgentIntentClassifier(),
                new ConversationHistory());
        return new AgentUseCase(factory);
    }

    private static AgentMessageRequestDTO request(String agentId, String message, Path cwd) {
        return new AgentMessageRequestDTO(agentId, null, null, cwd.toString(), message,
                null, null, null, null);
    }

    private static List<String> textsOf(List<Message> messages) {
        List<String> texts = new ArrayList<>();
        for (Message message : messages) {
            for (var block : message.content()) {
                if (block instanceof TextBlock text) {
                    texts.add(text.text());
                }
            }
        }
        return texts;
    }

    /** 按脚本依次回一句话的端口；每次请求都记录下来供断言。 */
    private static final class RecordingPort implements ILlmRuntimePort {

        private final List<String> answers;
        private final AtomicInteger cursor = new AtomicInteger();
        final List<GenerateOptions> seen = new ArrayList<>();

        RecordingPort(String... answers) {
            this.answers = List.of(answers);
        }

        @Override
        public Flow.Publisher<StreamChunk> stream(GenerateOptions options) {
            String answer;
            if ("intent-classification".equals(options.purpose())) {
                answer = "CHAT";
            } else {
                synchronized (seen) {
                    seen.add(options);
                }
                int index = Math.min(cursor.getAndIncrement(), answers.size() - 1);
                answer = answers.get(index);
            }
            List<StreamChunk> chunks = List.of(
                    new StreamChunk.BlockStart(0, "text"),
                    new StreamChunk.TextDelta(0, answer),
                    new StreamChunk.Finish(new FinishReason.Stop()));
            return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {
                private final AtomicBoolean started = new AtomicBoolean();

                @Override public void request(long n) {
                    if (n <= 0 || !started.compareAndSet(false, true)) {
                        return;
                    }
                    chunks.forEach(subscriber::onNext);
                    subscriber.onComplete();
                }

                @Override public void cancel() {
                    started.set(true);
                }
            });
        }

        @Override public void registerAdapter(String provider, LlmAdapter adapter) { }

        @Override public void unregisterAdapter(String provider) { }

        @Override public List<LlmAdapter.LlmProviderInfo> listProviders() { return List.of(); }

        @Override public List<LlmAdapter.LlmModelInfo> listModels(String provider) { return List.of(); }

        @Override public LlmAdapter.LlmResolvedModelInfo resolveModel(String provider, String model) {
            throw new UnsupportedOperationException("not used in this test");
        }
    }

    @Test
    void concurrentSecondRequestIsRejected(@TempDir Path cwd) throws Exception {
        // 这个桩在第一次请求里阻塞，模拟「上一轮还没跑完」
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        BlockingPort port = new BlockingPort(release, started);
        AgentUseCase useCase = newUseCase(port, new InMemorySessionEventStore());

        Thread firstThread = new Thread(() ->
                useCase.sendMessage(request("a-race", "帮我改一下", cwd)), "first-turn");
        firstThread.start();
        assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS), "第一轮应已开始");

        // 第二轮必须被明确拒绝，而不是排队或静默串流
        IllegalStateException error = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class,
                () -> useCase.sendMessage(request("a-race", "帮我修一下", cwd)));
        assertTrue(error.getMessage().contains("正在执行"), error.getMessage());

        release.countDown();
        firstThread.join(5_000);
    }

    /** 第一次请求卡住直到放行，用来制造「正在跑」的状态。 */
    private static final class BlockingPort implements ILlmRuntimePort {
        private final java.util.concurrent.CountDownLatch release;
        private final java.util.concurrent.CountDownLatch started;
        private final AtomicBoolean used = new AtomicBoolean();

        BlockingPort(java.util.concurrent.CountDownLatch release,
                     java.util.concurrent.CountDownLatch started) {
            this.release = release;
            this.started = started;
        }

        @Override
        public Flow.Publisher<StreamChunk> stream(GenerateOptions options) {
            List<StreamChunk> chunks = List.of(
                    new StreamChunk.BlockStart(0, "text"),
                    new StreamChunk.TextDelta(0, "答"),
                    new StreamChunk.Finish(new FinishReason.Stop()));
            return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {
                @Override public void request(long n) {
                    if (n <= 0) {
                        return;
                    }
                    if (used.compareAndSet(false, true)) {
                        started.countDown();
                        try {
                            release.await(5, java.util.concurrent.TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    chunks.forEach(subscriber::onNext);
                    subscriber.onComplete();
                }

                @Override public void cancel() { }
            });
        }

        @Override public void registerAdapter(String provider, LlmAdapter adapter) { }
        @Override public void unregisterAdapter(String provider) { }
        @Override public List<LlmAdapter.LlmProviderInfo> listProviders() { return List.of(); }
        @Override public List<LlmAdapter.LlmModelInfo> listModels(String provider) { return List.of(); }
        @Override public LlmAdapter.LlmResolvedModelInfo resolveModel(String provider, String model) {
            throw new UnsupportedOperationException("not used in this test");
        }
    }
}
