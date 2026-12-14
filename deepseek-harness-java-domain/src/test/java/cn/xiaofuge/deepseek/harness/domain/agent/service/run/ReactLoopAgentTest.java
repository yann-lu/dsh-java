package cn.xiaofuge.deepseek.harness.domain.agent.service.run;

import cn.xiaofuge.deepseek.harness.domain.llm.adapter.LlmAdapter;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.FinishReason;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.LlmErrorCodes;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.LlmFailure;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ContentBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolCallBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolCallPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolResultPayload;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.ToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolCallExecutor;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolLifecycleListener;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ReactLoopAgent} 单元测试：验证那个 while 的四条出口。
 *
 * <p>四条出口：模型要工具 → 执行 → 继续；模型不要工具 → 一步结束；
 * 每步都带着变长上下文和工具清单；模型失败 → 记错误并收口。</p>
 */
class ReactLoopAgentTest {

    /** 一次工具调用的参数，也用来验证回填内容没被吞。 */
    private static final String ECHO_ARG = "hello";

    /** 工具回的内容；模型第二轮必须能看到它。 */
    private static final String FINAL_TEXT = "最终答复";

    @Test
    void run_modelRequestsTool_executesAndContinuesToFinalAnswer() {
        SessionLog session = new SessionLog("s-loop");
        ToolRegistry registry = registryWithEcho();
        ReactLoopAgent agent = new ReactLoopAgent(new ScriptedPort(
                // 第 1 步：模型要调 echo
                toolCallChunks("call_1", "echo", "{\"text\":\"" + ECHO_ARG + "\"}"),
                // 第 2 步：模型拿到结果后给最终答复
                textChunks(FINAL_TEXT)));

        RecordingListener listener = new RecordingListener();
        ReactLoopAgent.TurnResult result = agent.run(template(), List.of(userMessage("请调用 echo")),
                session, registry, new ToolCallExecutor(registry, session, 2_000L),
                delta -> { }, reasoning -> { }, listener);

        assertEquals(null, result.error());
        assertEquals(2, result.steps(), "一步调工具 + 一步给答复");
        assertEquals(FINAL_TEXT, textOf(result.finalAssistant()));

        // 上下文轨迹：user → assistant(tool_call) → tool → assistant(答复)
        List<String> roles = result.messages().stream().map(Message::role).toList();
        assertEquals(List.of("user", "assistant", "tool", "assistant"), roles,
                "工具结果必须以 role=tool 回填，否则模型看不到它");

        // 事件账本：两步都开合，且 toolCall → toolResult 落在第一步里
        List<SessionEventType> types = session.events().stream().map(SessionEvent::type).toList();
        assertEquals(2, types.stream().filter(t -> t == SessionEventType.STEP_START).count());
        assertEquals(2, types.stream().filter(t -> t == SessionEventType.STEP_END).count());
        assertTrue(session.events().stream().anyMatch(e -> e instanceof SessionEvent.ToolCall));
        assertTrue(session.events().stream().anyMatch(e -> e instanceof SessionEvent.ToolResult));
        assertEquals(SessionEventType.TURN_END, types.get(types.size() - 1), "回合最后要收口");

        // 只在第一步执行工具，第二步不该再执行
        assertEquals(List.of("call", "result"), listener.phases);
        assertEquals("echo", listener.callPayload.name());
        assertFalse(listener.resultPayload.error());
    }

    @Test
    void run_noToolRequest_finishesInOneStep() {
        SessionLog session = new SessionLog("s-one");
        ToolRegistry registry = registryWithEcho();
        ReactLoopAgent agent = new ReactLoopAgent(new ScriptedPort(textChunks("你好")));

        ReactLoopAgent.TurnResult result = agent.run(template(), List.of(userMessage("你好")),
                session, registry, new ToolCallExecutor(registry, session, 2_000L),
                delta -> { }, reasoning -> { }, ToolLifecycleListener.NOOP);

        assertEquals(1, result.steps(), "没有工具调用就该一步结束");
        assertEquals(null, result.error());
        assertEquals("你好", textOf(result.finalAssistant()));
        assertEquals(List.of("user", "assistant"), result.messages().stream().map(Message::role).toList());
    }

    @Test
    void run_toolSchemasSentWithEveryRequest_andContextGrows() {
        SessionLog session = new SessionLog("s-schema");
        ToolRegistry registry = registryWithEcho();
        ScriptedPort port = new ScriptedPort(
                toolCallChunks("call_9", "echo", "{\"text\":\"" + ECHO_ARG + "\"}"),
                textChunks(FINAL_TEXT));
        ReactLoopAgent agent = new ReactLoopAgent(port);

        agent.run(template(), List.of(userMessage("调用 echo")),
                session, registry, new ToolCallExecutor(registry, session, 2_000L),
                delta -> { }, reasoning -> { }, ToolLifecycleListener.NOOP);

        List<GenerateOptions> seen = port.seen;
        assertEquals(2, seen.size(), "两步 = 两次请求模型");
        for (GenerateOptions options : seen) {
            assertNotNull(options.tools(), "每步都要重发工具清单，否则第 2 步模型看不见工具");
            assertEquals(List.of("echo"), options.tools().stream().map(t -> t.name()).toList());
        }
        assertTrue(seen.get(1).messages().size() > seen.get(0).messages().size(),
                "第 2 次请求必须带着新增的 assistant + tool 消息");
        assertEquals("deepseek", seen.get(0).provider());
        assertEquals("mock-model", seen.get(0).model());
    }

    @Test
    void run_llmFails_returnsErrorAndEndsTurn() {
        SessionLog session = new SessionLog("s-err");
        ToolRegistry registry = registryWithEcho();
        ReactLoopAgent agent = new ReactLoopAgent(new ScriptedPort(
                List.of(new StreamChunk.Finish(new FinishReason.Error(
                        new LlmFailure("配额用尽", LlmErrorCodes.QUOTA_EXCEEDED))))));

        ReactLoopAgent.TurnResult result = agent.run(template(), List.of(userMessage("你好")),
                session, registry, new ToolCallExecutor(registry, session, 2_000L),
                delta -> { }, reasoning -> { }, ToolLifecycleListener.NOOP);

        assertNotNull(result.error(), "模型失败要如实报错，不能静默返回空答复");
        assertTrue(result.error().contains("配额用尽"), "应透传失败原因: " + result.error());
        assertEquals(SessionEventType.TURN_END, session.events().get(session.size() - 1).type(),
                "失败也要收口，否则会话永远停在 running");
    }

    // ── 造数据 ───────────────────────────────────────────────────

    private static GenerateOptions template() {
        return new GenerateOptions("deepseek", "mock-model", "medium", List.of(), "system",
                null, 1.0, 192, null, "session-x", "", "http://localhost/v1", "key");
    }

    private static Message userMessage(String text) {
        return Message.createUser(List.of(new TextBlock(text)), new MessageSource.UserResources());
    }

    /** 一个只有 echo 工具的目录：回填内容里带上参数，方便断言。 */
    private static InMemoryToolRegistry registryWithEcho() {
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        registry.register(new ToolDefinition() {
            @Override public String name() { return "echo"; }

            @Override public String description() { return "回显参数"; }

            @Override public Map<String, Object> parameters() {
                return Map.of("type", "object", "properties", Map.of("text", Map.of("type", "string")));
            }

            @Override public ToolExecutionResult execute(Map<String, Object> args) {
                return ToolExecutionResult.ok("echo: " + args.get("text"));
            }
        });
        return registry;
    }

    private static List<StreamChunk> toolCallChunks(String callId, String name, String arguments) {
        return List.of(
                new StreamChunk.BlockStart(0, "tool-call"),
                new StreamChunk.ToolCallDelta(0, callId, name, arguments),
                new StreamChunk.Finish(new FinishReason.ToolCalls()));
    }

    private static List<StreamChunk> textChunks(String text) {
        List<StreamChunk> chunks = new ArrayList<>();
        chunks.add(new StreamChunk.BlockStart(0, "text"));
        chunks.add(new StreamChunk.TextDelta(0, text));
        chunks.add(new StreamChunk.Finish(new FinishReason.Stop()));
        return chunks;
    }

    private static String textOf(Message message) {
        if (message == null) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (ContentBlock block : message.content()) {
            if (block instanceof TextBlock textBlock) {
                text.append(textBlock.text());
            }
            if (block instanceof ToolCallBlock) {
                text.append("[tool_call]");
            }
        }
        return text.toString();
    }

    /**
     * 按脚本轮流返回：第 n 次请求用第 n 段 chunk。
     * <p>同步投递——异步分发会让断言先于数据到达而失败。</p>
     */
    private static final class ScriptedPort implements ILlmRuntimePort {

        private final List<List<StreamChunk>> script;
        private final AtomicInteger cursor = new AtomicInteger();
        final List<GenerateOptions> seen = new ArrayList<>();

        @SafeVarargs
        ScriptedPort(List<StreamChunk>... script) {
            this.script = List.of(script);
        }

        @Override
        public Flow.Publisher<StreamChunk> stream(GenerateOptions options) {
            synchronized (seen) {
                seen.add(options);
            }
            int index = Math.min(cursor.getAndIncrement(), script.size() - 1);
            List<StreamChunk> chunks = script.get(index);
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

    private static final class RecordingListener implements ToolLifecycleListener {

        final List<String> phases = new ArrayList<>();
        ToolCallPayload callPayload;
        ToolResultPayload resultPayload;

        @Override public void onCall(ToolCallPayload payload) {
            phases.add("call");
            callPayload = payload;
        }

        @Override public void onResult(ToolResultPayload payload) {
            phases.add("result");
            resultPayload = payload;
        }
    }
}
