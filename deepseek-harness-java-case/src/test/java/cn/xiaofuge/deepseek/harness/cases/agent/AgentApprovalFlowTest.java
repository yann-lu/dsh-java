package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.cases.config.LlmRequestTemplateProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentIntentClassifier;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentRunRegistry;
import cn.xiaofuge.deepseek.harness.domain.agent.service.ConversationHistory;
import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.agent.service.run.RuntimeApprovalBroker;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.LlmAdapter;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.FinishReason;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.InMemorySessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.tool.sandbox.SandboxMode;
import cn.xiaofuge.deepseek.harness.domain.tool.service.PermissionMatrix;
import cn.xiaofuge.deepseek.harness.domain.tool.service.RuntimeApprovalGate.Verdict;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第 06 站的端到端验收：工具调用真的会「挂起等人」。
 *
 * <p>这条用例把生产里的两个线程搬进了测试：</p>
 * <ul>
 *   <li>Agent 线程跑整条管线，卡在审批门禁上；</li>
 *   <li>测试主线程扮演前端：轮询待办 → 提交裁决 → Agent 线程被唤醒继续。</li>
 * </ul>
 *
 * <p>只测「门禁返回 ALLOW」是不够的——那样测不出阻塞在哪里、
 * 也测不出裁决能不能真的唤醒它。</p>
 */
class AgentApprovalFlowTest {

    @Test
    void shellToolSuspendsThenExecutesAfterApproval(@TempDir Path cwd) throws Exception {
        RuntimeApprovalBroker broker = new RuntimeApprovalBroker(5_000);
        AgentUseCase useCase = useCase(broker);

        CompletableFuture<AgentMessageResponseDTO> turn = new CompletableFuture<>();
        Thread agent = new Thread(() -> {
            try {
                turn.complete(useCase.sendMessage(request("a-approve", "执行 echo hi", cwd)));
            } catch (RuntimeException e) {
                turn.completeExceptionally(e);
            }
        }, "agent-turn");
        agent.start();

        // 1. 它应该挂起，并出现在待办里
        String approvalId = awaitPending(broker);
        assertEquals("shell_execute", broker.listPending().get(0).toolName());

        // 2. 放行一次
        assertTrue(broker.resolve(approvalId, Verdict.ALLOW_ONCE));

        // 3. 被唤醒后继续跑，工具真的执行了
        AgentMessageResponseDTO response = turn.get(5, TimeUnit.SECONDS);
        agent.join(2_000);
        assertNull(response.error(), "审批通过后本轮应正常结束");

        String toolMessage = response.messages().stream()
                .filter(m -> "tool".equals(m.get("role")))
                .map(m -> String.valueOf(m.get("content")))
                .findFirst().orElse("");
        assertTrue(toolMessage.contains("hi"), "审批通过后工具应真的执行并回填输出：" + toolMessage);
        assertEquals(0, broker.pendingCount(), "裁决后待办要清空");
    }

    @Test
    void deniedApproval_blocksToolButTurnStillEnds(@TempDir Path cwd) throws Exception {
        RuntimeApprovalBroker broker = new RuntimeApprovalBroker(5_000);
        AgentUseCase useCase = useCase(broker);

        CompletableFuture<AgentMessageResponseDTO> turn = new CompletableFuture<>();
        new Thread(() -> turn.complete(useCase.sendMessage(request("a-deny", "执行 echo hi", cwd)))).start();

        String approvalId = awaitPending(broker);
        broker.resolve(approvalId, Verdict.DENY);

        AgentMessageResponseDTO response = turn.get(5, TimeUnit.SECONDS);
        assertNull(response.error(), "拒绝不是系统错误，会话要能正常收口");

        String toolMessage = response.messages().stream()
                .filter(m -> "tool".equals(m.get("role")))
                .map(m -> String.valueOf(m.get("content")))
                .findFirst().orElse("");
        assertTrue(toolMessage.contains("审批"), "拒绝原因要回填给模型：" + toolMessage);
        assertTrue(toolMessage.contains("未执行"), toolMessage);
    }

    // ── 脚手架 ───────────────────────────────────────────────────

    private static AgentUseCase useCase(RuntimeApprovalBroker broker) {
        AgentRunRegistry registry = new AgentRunRegistry(
                null,
                PermissionMatrix.of(List.of("shell_execute")),
                broker,
                null,
                SandboxMode.WORKSPACE_WRITE);
        AgentMessageFactory factory = new AgentMessageFactory(
                registry,
                new InMemorySessionEventStore(),
                new ScriptedPort(),
                LlmRequestTemplateProvider.forTest("http://localhost/v1", "key", "mock-model"),
                new SystemPromptAssembler(),
                new AgentIntentClassifier(),
                new ConversationHistory());
        return new AgentUseCase(factory);
    }

    private static AgentMessageRequestDTO request(String agentId, String message, Path cwd) {
        return new AgentMessageRequestDTO(agentId, null, null, cwd.toString(), message,
                null, null, null, null);
    }

    private static String awaitPending(RuntimeApprovalBroker broker) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3_000;
        while (System.currentTimeMillis() < deadline && broker.pendingCount() == 0) {
            Thread.sleep(10);
        }
        assertEquals(1, broker.pendingCount(), "工具调用应挂起并出现在待办中");
        return broker.listPending().get(0).approvalId();
    }

    /** 第一次请求要 shell_execute，第二次给最终答复。 */
    private static final class ScriptedPort implements ILlmRuntimePort {

        private final AtomicInteger cursor = new AtomicInteger();

        @Override
        public Flow.Publisher<StreamChunk> stream(GenerateOptions options) {
            List<StreamChunk> chunks = cursor.getAndIncrement() == 0
                    ? List.of(
                            new StreamChunk.BlockStart(0, "tool-call"),
                            new StreamChunk.ToolCallDelta(0, "call_shell", "shell_execute",
                                    "{\"command\":\"echo hi\"}"),
                            new StreamChunk.Finish(new FinishReason.ToolCalls()))
                    : List.of(
                            new StreamChunk.BlockStart(0, "text"),
                            new StreamChunk.TextDelta(0, "完成"),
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
