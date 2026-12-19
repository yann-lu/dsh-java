package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.cases.config.LlmRequestTemplateProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentIntentClassifier;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentRunRegistry;
import cn.xiaofuge.deepseek.harness.domain.agent.service.ConversationHistory;
import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.agent.service.compaction.BasicCompactionEngine;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.LlmAdapter;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.FinishReason;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.InMemorySessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第 07 站两条端到端能力：重启后恢复、超阈值压缩。
 *
 * <p>「重启」用「丢掉 AgentUseCase 与 AgentRunRegistry、复用同一个 store」来模拟——
 * 这正是进程重启后还剩下的东西（数据库）。比真的重启进程更快，测的东西是一样的。</p>
 */
class AgentPersistenceFlowTest {

    @Test
    void newRegistry_restoresSessionFromStore(@TempDir Path cwd) {
        InMemorySessionEventStore store = new InMemorySessionEventStore();
        ScriptedPort port = new ScriptedPort("第一答", "第二答");

        AgentMessageResponseDTO first = useCase(port, store, null).sendMessage(
                request("a-restore", "记住我叫小鲁", cwd));

        // 模拟重启：新的 Registry、新的 Case，只有 store 是同一个
        AgentMessageResponseDTO second = useCase(port, store, null).sendMessage(
                request("a-restore", "我叫什么？", cwd));

        assertEquals(first.sessionId(), second.sessionId(), "恢复后必须沿用同一个 sessionId");
        assertTrue(textsOf(port.seen.get(1).messages()).contains("记住我叫小鲁"),
                "恢复出来的历史必须带上一轮内容：" + textsOf(port.seen.get(1).messages()));
        assertNull(second.error());
    }

    @Test
    void compactionSummarizesOldHistory_andNextTurnSeesSummary(@TempDir Path cwd) {
        InMemorySessionEventStore store = new InMemorySessionEventStore();
        ScriptedPort port = new ScriptedPort("答一", "答二", "答三");
        BasicCompactionEngine engine = new BasicCompactionEngine(5, 2);

        AgentUseCase useCase = useCase(port, store, engine, transcript -> "摘要X");

        useCase.sendMessage(request("a-compact", "第一句比较长的话", cwd));
        useCase.sendMessage(request("a-compact", "第二句比较长的话", cwd));
        useCase.sendMessage(request("a-compact", "第三句比较长的话", cwd));

        String sessionId = store.findLatestHeaderByAgent("a-compact").orElseThrow().sessionId();
        List<SessionEvent> events = store.readAll(sessionId);
        assertTrue(events.stream().anyMatch(e -> e.type() == SessionEventType.SESSION_COMPACT),
                "超过阈值后必须写出压缩事件");

        List<String> thirdRequestHistory = textsOf(port.seen.get(2).messages());
        assertTrue(thirdRequestHistory.stream().anyMatch(t -> t.contains("【此前对话摘要】摘要X")),
                "下一轮发给模型的必须是摘要而不是旧原文：" + thirdRequestHistory);
        assertTrue(thirdRequestHistory.stream().noneMatch(t -> t.contains("第一句比较长的话")),
                "被压缩的原文不该再发给模型：" + thirdRequestHistory);
    }

    // ── 脚手架 ───────────────────────────────────────────────────

    private static AgentUseCase useCase(ILlmRuntimePort port,
                                        InMemorySessionEventStore store,
                                        BasicCompactionEngine engine) {
        return useCase(port, store, engine, transcript -> "摘要");
    }

    private static AgentUseCase useCase(ILlmRuntimePort port,
                                        InMemorySessionEventStore store,
                                        BasicCompactionEngine engine,
                                        cn.xiaofuge.deepseek.harness.domain.agent.service.compaction.ConversationSummarizer summarizer) {
        AgentMessageFactory factory = new AgentMessageFactory(
                new AgentRunRegistry(),
                store,
                port,
                LlmRequestTemplateProvider.forTest("http://localhost/v1", "key", "mock-model"),
                new SystemPromptAssembler(),
                new AgentIntentClassifier(),
                new ConversationHistory(),
                engine,
                summarizer);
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

    /** 按脚本依次回话；记录每次请求的 options。 */
    private static final class ScriptedPort implements ILlmRuntimePort {

        private final List<String> answers;
        private final AtomicInteger cursor = new AtomicInteger();
        final List<GenerateOptions> seen = new ArrayList<>();

        ScriptedPort(String... answers) {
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
                answer = answers.get(Math.min(cursor.getAndIncrement(), answers.size() - 1));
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
}
