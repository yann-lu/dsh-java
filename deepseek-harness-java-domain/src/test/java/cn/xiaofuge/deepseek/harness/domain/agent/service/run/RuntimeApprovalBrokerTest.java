package cn.xiaofuge.deepseek.harness.domain.agent.service.run;

import cn.xiaofuge.deepseek.harness.domain.tool.service.RuntimeApprovalGate.ApprovalRequest;
import cn.xiaofuge.deepseek.harness.domain.tool.service.RuntimeApprovalGate.Verdict;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 审批中转站：挂起、唤醒、超时、批量裁决。
 *
 * <p>挂起是<b>真的阻塞一个线程</b>，所以测试必须另开线程等待，主线程去裁决——
 * 这样测的才是生产里的真实时序（Agent 线程 ≠ HTTP 线程）。</p>
 */
class RuntimeApprovalBrokerTest {

    private static ApprovalRequest request(String sessionId) {
        return new ApprovalRequest(sessionId, "shell_execute", "ls", Map.of("command", "ls"));
    }

    @Test
    void resolveWakesTheWaitingThread() throws Exception {
        RuntimeApprovalBroker broker = new RuntimeApprovalBroker(5_000);
        CompletableFuture<Verdict> verdictFuture = new CompletableFuture<>();

        Thread agent = new Thread(() -> verdictFuture.complete(broker.requestApproval(request("s-1"))));
        agent.start();

        // 等它挂起
        String approvalId = awaitPending(broker);
        assertTrue(broker.resolve(approvalId, Verdict.ALLOW_ONCE));

        agent.join(3_000);
        assertEquals(Verdict.ALLOW_ONCE, verdictFuture.get(1, TimeUnit.SECONDS));
        assertEquals(0, broker.pendingCount(), "裁决后待办必须消失");
    }

    @Test
    void timeout_deniesAndClearsPending() {
        RuntimeApprovalBroker broker = new RuntimeApprovalBroker(80);

        long started = System.currentTimeMillis();
        Verdict verdict = broker.requestApproval(request("s-2"));

        assertEquals(Verdict.DENY, verdict, "等不到人必须按拒绝处理");
        assertTrue(System.currentTimeMillis() - started >= 60, "应该真的等过");
        assertEquals(0, broker.pendingCount());
    }

    @Test
    void resolveBySession_wakesAllPendingOfThatSessionOnly() throws Exception {
        RuntimeApprovalBroker broker = new RuntimeApprovalBroker(5_000);
        CompletableFuture<Verdict> a = new CompletableFuture<>();
        CompletableFuture<Verdict> b = new CompletableFuture<>();

        new Thread(() -> a.complete(broker.requestApproval(request("s-a")))).start();
        awaitPendingOrCount(broker, 1);
        new Thread(() -> b.complete(broker.requestApproval(request("s-b")))).start();
        awaitPendingOrCount(broker, 2);

        assertEquals(1, broker.resolveSession("s-a", Verdict.ALLOW_SESSION));
        assertEquals(Verdict.ALLOW_SESSION, a.get(2, TimeUnit.SECONDS));
        assertEquals(1, broker.pendingCount(), "另一个会话的待办必须还在");

        assertFalse(broker.resolve("no-such-id", Verdict.DENY));
        broker.resolveSession("s-b", Verdict.DENY);
    }

    @Test
    void pendingView_carriesWhatHumanNeedsToSee() throws Exception {
        RuntimeApprovalBroker broker = new RuntimeApprovalBroker(200);
        Thread agent = new Thread(() -> broker.requestApproval(
                new ApprovalRequest("s-3", "shell_execute", "rm -rf build", Map.of("command", "rm -rf build"))));
        agent.start();
        awaitPendingOrCount(broker, 1);

        RuntimeApprovalBroker.PendingApprovalView view = broker.listPending().get(0);
        assertEquals("s-3", view.sessionId());
        assertEquals("shell_execute", view.toolName());
        assertEquals("rm -rf build", view.displayCommand());

        broker.resolve(view.approvalId(), Verdict.DENY);
        agent.join(2_000);
    }

    private static String awaitPending(RuntimeApprovalBroker broker) throws InterruptedException {
        awaitPendingOrCount(broker, 1);
        return broker.listPending().get(0).approvalId();
    }

    private static void awaitPendingOrCount(RuntimeApprovalBroker broker, int expected)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3_000;
        while (System.currentTimeMillis() < deadline && broker.pendingCount() < expected) {
            Thread.sleep(10);
        }
        assertEquals(expected, broker.pendingCount(), "等待中的审批没有出现在待办里");
    }
}
