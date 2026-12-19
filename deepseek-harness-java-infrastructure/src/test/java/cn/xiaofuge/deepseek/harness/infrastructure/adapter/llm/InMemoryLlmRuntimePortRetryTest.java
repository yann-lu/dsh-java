package cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm;

import cn.xiaofuge.deepseek.harness.domain.llm.adapter.LlmAdapter;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.ResolvedRetryPolicy;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.FinishReason;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.LlmErrorCodes;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.LlmFailure;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemoryLlmRuntimePortRetryTest {

    @Test
    void retriesRetryableFailureBeforeAnyChunkAndEmitsRetry() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        ResolvedRetryPolicy policy = new ResolvedRetryPolicy.Normal(
                1, 10, 0, 2, List.of(LlmErrorCodes.SERVER));
        InMemoryLlmRuntimePort port = new InMemoryLlmRuntimePort();
        port.registerAdapter("test", new ScriptedAdapter(policy, () -> {
            if (attempts.incrementAndGet() == 1) {
                return List.of(new StreamChunk.Finish(new FinishReason.Error(
                        new LlmFailure("upstream unavailable", LlmErrorCodes.SERVER))));
            }
            return successChunks("ok");
        }));

        List<StreamChunk> chunks = collect(port.stream(options("test")));

        assertEquals(2, attempts.get());
        StreamChunk.Retry retry = assertInstanceOf(StreamChunk.Retry.class, chunks.get(0));
        assertEquals(1, retry.attempt());
        assertEquals(2, retry.maxAttempts());
        assertEquals("upstream unavailable", retry.failureMessage());
        StreamChunk.Finish finish = assertInstanceOf(StreamChunk.Finish.class, chunks.get(chunks.size() - 1));
        assertTrue(finish.reason() instanceof FinishReason.Stop);
    }

    @Test
    void reportsRetryCountWhenBudgetExhausted() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        ResolvedRetryPolicy policy = new ResolvedRetryPolicy.Normal(
                1, 10, 0, 2, List.of(LlmErrorCodes.SERVER));
        InMemoryLlmRuntimePort port = new InMemoryLlmRuntimePort();
        port.registerAdapter("test", new ScriptedAdapter(policy, () -> {
            attempts.incrementAndGet();
            return List.of(new StreamChunk.Finish(new FinishReason.Error(
                    new LlmFailure("upstream unavailable", LlmErrorCodes.SERVER))));
        }));

        List<StreamChunk> chunks = collect(port.stream(options("test")));

        assertEquals(3, attempts.get());
        assertEquals(2, chunks.stream().filter(StreamChunk.Retry.class::isInstance).count());
        StreamChunk.Finish finish = assertInstanceOf(StreamChunk.Finish.class, chunks.get(chunks.size() - 1));
        FinishReason.Error error = assertInstanceOf(FinishReason.Error.class, finish.reason());
        assertEquals("upstream unavailable（已重试 2 次）", error.failure().message());
    }

    @Test
    void doesNotRetryAfterContentAlreadyForwarded() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        ResolvedRetryPolicy policy = new ResolvedRetryPolicy.Always(1, 10, 0);
        InMemoryLlmRuntimePort port = new InMemoryLlmRuntimePort();
        port.registerAdapter("test", new ScriptedAdapter(policy, () -> {
            attempts.incrementAndGet();
            return List.of(
                    new StreamChunk.TextDelta(0, "partial"),
                    new StreamChunk.Finish(new FinishReason.Error(
                            new LlmFailure("mid-stream failure", LlmErrorCodes.SERVER))));
        }));

        List<StreamChunk> chunks = collect(port.stream(options("test")));

        assertEquals(1, attempts.get());
        assertTrue(chunks.stream().noneMatch(StreamChunk.Retry.class::isInstance));
        StreamChunk.Finish finish = assertInstanceOf(StreamChunk.Finish.class, chunks.get(chunks.size() - 1));
        assertTrue(finish.reason() instanceof FinishReason.Error);
    }

    @Test
    void fallbackFactoryCreatesAdapterForUnregisteredProvider() throws Exception {
        InMemoryLlmRuntimePort port = new InMemoryLlmRuntimePort();
        port.setFallbackFactory(provider -> new ScriptedAdapter(null,
                () -> successChunks("from-" + provider)));

        collect(port.stream(options("brand-new-provider")));

        assertTrue(port.hasAdapter("brand-new-provider"));
        assertTrue(port.listProviders().stream().anyMatch(p -> "brand-new-provider".equals(p.id())));
    }

    private static GenerateOptions options(String provider) {
        return new GenerateOptions(
                provider, "test-model", null, List.of(), null, null,
                null, null, null, null, null, null, null);
    }

    private static List<StreamChunk> successChunks(String content) {
        return List.of(
                new StreamChunk.BlockStart(0, "text"),
                new StreamChunk.TextDelta(0, content),
                new StreamChunk.BlockEnd(0, new TextBlock(content)),
                new StreamChunk.Finish(new FinishReason.Stop()));
    }

    private static List<StreamChunk> collect(Flow.Publisher<StreamChunk> publisher) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        List<StreamChunk> chunks = new CopyOnWriteArrayList<>();
        publisher.subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(StreamChunk item) {
                chunks.add(item);
            }

            @Override
            public void onError(Throwable throwable) {
                done.countDown();
            }

            @Override
            public void onComplete() {
                done.countDown();
            }
        });
        assertTrue(done.await(5, TimeUnit.SECONDS));
        return chunks;
    }

    private static final class ScriptedAdapter implements LlmAdapter {

        private final ResolvedRetryPolicy policy;
        private final Supplier<List<StreamChunk>> script;

        private ScriptedAdapter(ResolvedRetryPolicy policy, Supplier<List<StreamChunk>> script) {
            this.policy = policy;
            this.script = script;
        }

        @Override
        public Flow.Publisher<StreamChunk> stream(GenerateOptions options) {
            List<StreamChunk> chunks = script.get();
            return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {
                @Override
                public void request(long n) {
                    new Thread(() -> {
                        chunks.forEach(subscriber::onNext);
                        subscriber.onComplete();
                    }, "scripted-adapter").start();
                }

                @Override
                public void cancel() {
                }
            });
        }

        @Override
        public List<LlmModelInfo> listModels(String provider) {
            return List.of();
        }

        @Override
        public LlmResolvedModelInfo resolveModel(String provider, String model) {
            throw new UnsupportedOperationException();
        }

        @Override
        public LlmProviderInfo providerInfo(String provider) {
            return new LlmProviderInfo(provider, provider);
        }

        @Override
        public String providerId() {
            return "test";
        }

        @Override
        public ResolvedRetryPolicy retryPolicy(String provider) {
            return policy;
        }
    }
}
