package cn.xiaofuge.deepseek.harness.domain.agent.service.run;

import cn.xiaofuge.deepseek.harness.domain.tool.service.RuntimeApprovalGate.ApprovalRequest;
import cn.xiaofuge.deepseek.harness.domain.tool.service.RuntimeApprovalGate.Verdict;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 运行期审批的中转站：把「阻塞等待」和「HTTP 提交裁决」这两件本来不在一起的事接上。
 *
 * <pre>
 * Agent 线程：requestApproval(请求)  ──┐
 *                                    ├─ pending Map ── 前端轮询 GET /pending
 * HTTP 线程： resolve(id, 裁决)  ────┘         │
 *                                    └─ future.complete → Agent 线程被唤醒
 * </pre>
 *
 * <p><b>为什么用 {@link CompletableFuture} 而不是 wait/notify</b>：一个 Broker 要同时
 * 挂起多个会话的多个审批，wait/notify 需要自己维护锁和条件队列；Future 本身就是一个
 * 单次的「等待/唤醒」原语，天然一对一，还自带超时。</p>
 *
 * <p><b>超时必须 DENY</b>：等不到人不能一直挂着——Agent 线程被占死，会话永远卡在 RUNNING。
 * 十分钟是折中：人可能去开会了，但也不能无限等。</p>
 *
 * <p><b>内存实现</b>：重启即丢。多实例部署必须换 Redis/DB 之类的外部协调，
 * 这是刻意留到后续站点的事情，不在这一站假装解决了。</p>
 *
 * @author luyan
 */
public class RuntimeApprovalBroker {

    /** 默认等待 10 分钟；与工具执行超时是两回事——审批慢是正常的，工具跑得慢不是。 */
    public static final long DEFAULT_TIMEOUT_MS = 600_000L;

    private final ConcurrentMap<String, Pending> pending = new ConcurrentHashMap<>();
    private final long timeoutMs;

    public RuntimeApprovalBroker() {
        this(DEFAULT_TIMEOUT_MS);
    }

    public RuntimeApprovalBroker(long timeoutMs) {
        this.timeoutMs = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
    }

    /**
     * 挂起当前线程，直到有人裁决或超时。
     *
     * <p>由 {@code MatrixRuntimeApprovalGate} 的 askHandler 调用，也就是说它跑在
     * Agent 的工作线程上——阻塞这里只影响这一轮对话，不影响 HTTP 线程池。</p>
     */
    public Verdict requestApproval(ApprovalRequest request) {
        String approvalId = UUID.randomUUID().toString();
        CompletableFuture<Verdict> future = new CompletableFuture<>();
        pending.put(approvalId, new Pending(approvalId, request, future, Instant.now()));
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return Verdict.DENY;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Verdict.CANCEL;
        } catch (Exception e) {
            return Verdict.DENY;
        } finally {
            // 无论怎么离开（裁决/超时/中断），这条待办都必须消失，否则前端会一直看到它
            pending.remove(approvalId);
        }
    }

    /**
     * 提交裁决。
     *
     * @return true = 裁决被接受；false = 这条审批不存在或已经裁决过了
     */
    public boolean resolve(String approvalId, Verdict verdict) {
        if (approvalId == null) {
            return false;
        }
        Pending item = pending.get(approvalId);
        if (item == null) {
            return false;
        }
        return item.future.complete(verdict == null ? Verdict.DENY : verdict);
    }

    /**
     * 按会话批量裁决：验收脚本里只有 sessionId（前端也常常只知道会话），
     * 用它一次性放行该会话所有待办。
     *
     * @return 实际被裁决的条数
     */
    public int resolveSession(String sessionId, Verdict verdict) {
        if (sessionId == null) {
            return 0;
        }
        int resolved = 0;
        for (Pending item : pending.values()) {
            if (sessionId.equals(item.request.sessionId()) && item.future.complete(verdict)) {
                resolved++;
            }
        }
        return resolved;
    }

    /** 当前所有待决审批，供前端轮询。 */
    public List<PendingApprovalView> listPending() {
        return pending.values().stream()
                .map(item -> new PendingApprovalView(
                        item.id,
                        item.request.sessionId(),
                        item.request.toolName(),
                        item.request.displayCommand(),
                        item.request.arguments(),
                        item.createdAt.toString()))
                .sorted((a, b) -> a.createdAt().compareTo(b.createdAt()))
                .toList();
    }

    public int pendingCount() {
        return pending.size();
    }

    private record Pending(String id, ApprovalRequest request,
                           CompletableFuture<Verdict> future, Instant createdAt) {
    }

    /** 给前端的待办视图（不含 Future）。 */
    public record PendingApprovalView(
            String approvalId,
            String sessionId,
            String toolName,
            String displayCommand,
            Map<String, Object> arguments,
            String createdAt
    ) {
    }
}
