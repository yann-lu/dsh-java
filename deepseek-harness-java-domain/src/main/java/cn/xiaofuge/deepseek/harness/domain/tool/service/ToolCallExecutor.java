package cn.xiaofuge.deepseek.harness.domain.tool.service;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ContentBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolCallBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolResultBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolCallPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolResultPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.ToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookEvent;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookOutcome;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookPoint;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 工具执行链：把模型吐的一个 tool_call 变成一条可回填的结果。
 *
 * <p>第 06 站起，执行前多了三道闸，顺序<b>有意如此</b>：</p>
 * <pre>
 *   查工具 → 解析参数 → PRE Hook → 审批门禁 → 真正执行 → POST Hook
 * </pre>
 * <ul>
 *   <li>查工具/解析参数在最前：后面所有闸都需要「名字 + 参数」，而且这两步失败
 *       根本不该去打扰人；</li>
 *   <li>PRE Hook 在审批之前：自动化规则能判的事情，不必占用人的注意力。
 *       Hook 拦了就直接回填原因，模型可以换个方式；</li>
 *   <li>审批在最后一道：它最慢（可能要等人），只在真要被拦住时才付这个代价；</li>
 *   <li>POST Hook 只观察，不改变结果——它跑在结果已成事实之后，改了会破坏事件账本。</li>
 * </ul>
 *
 * <p><b>关键：任何一步失败都不抛异常。</b>工具不存在、参数非法、Hook 拦截、审批拒绝、
 * 超时、工具内部报错，全部打包成一条 error=true 的结果回填给模型，让模型自己调整下一轮。
 * 抛异常会把整个会话炸掉，而模型的幻觉工具名是常态。</p>
 *
 * <p>两条可插拔缝：{@link RuntimeApprovalGate}（谁放行）与 {@link HookService}（规则）。
 * 执行器只认接口，不认识权限矩阵、Broker、REST——这是本轮「简化但不丢扩展点」的核心。</p>
 *
 * <p>简化说明：原版有 {@code ToolArgumentsParser} 端口、并行调度、产物登记；
 * 这里直连 Jackson，串行执行。</p>
 *
 * @author luyan
 */
public class ToolCallExecutor {

    /**
     * 工具执行工作线程池：所有执行器共用一份，daemon 线程。
     *
     * <p>为什么是 static：以前每个 {@code AgentRun} 建一个 {@code ToolCallExecutor}，
     * 每个执行器又建一个线程池，而线程池从不 shutdown——会话越多泄漏越多。
     * 池本身是无状态的（只负责「把阻塞的 tool.execute 挪出驱动线程」），
     * 共享一份既省资源又没有生命周期要管。</p>
     */
    private static final ExecutorService WORKER = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "tool-executor");
        thread.setDaemon(true);
        return thread;
    });

    private final ToolRegistry registry;
    private final SessionLog session;
    private final ObjectMapper objectMapper;
    private final long timeoutMs;

    /** 可空：为空时等价 allowAll。装配层按会话注入。 */
    private volatile RuntimeApprovalGate approvalGate = RuntimeApprovalGate.allowAll();

    /** 可空：为空时没有任何 Hook。 */
    private volatile HookService hookService;

    public ToolCallExecutor(ToolRegistry registry, SessionLog session, long timeoutMs) {
        this.registry = registry;
        this.session = session;
        this.objectMapper = new ObjectMapper();
        this.timeoutMs = timeoutMs;
    }

    /** 注入审批门禁；传 null 表示恢复「全部放行」。 */
    public void setApprovalGate(RuntimeApprovalGate gate) {
        this.approvalGate = gate == null ? RuntimeApprovalGate.allowAll() : gate;
    }

    public void setHookService(HookService hookService) {
        this.hookService = hookService;
    }

    /**
     * 执行一次工具调用，并把它的事实写进会话事件账本。
     *
     * @return 回填给模型的工具结果块（永远非 null，失败也只是 error=true）
     */
    public ToolResultBlock execute(long turn, long step, ToolCallBlock call, ToolLifecycleListener listener) {
        ToolLifecycleListener notify = listener != null ? listener : ToolLifecycleListener.NOOP;
        ToolCallPayload callPayload = new ToolCallPayload(
                turn, step, call.id(), call.name(), call.arguments());

        session.append(SessionEventFactory.toolCall(
                turn, step, call.id(), call.name(), call.arguments()));
        notify.onCall(callPayload);

        long startedAt = System.currentTimeMillis();
        ToolExecutionResult result = runSafely(call, notify, callPayload);
        long durationMs = System.currentTimeMillis() - startedAt;

        String content = textOf(result.content());
        session.append(SessionEventFactory.toolResult(
                turn, step, call.id(), call.name(), result.error(), content, durationMs));
        notify.onResult(new ToolResultPayload(
                turn, step, call.id(), call.name(), result.error(), content, durationMs));

        return new ToolResultBlock(call.id(), result.content(), result.error());
    }

    /** 查找 → 解析 → Hook → 审批 → 带超时执行；所有失败都转成 error 结果。 */
    private ToolExecutionResult runSafely(ToolCallBlock call, ToolLifecycleListener notify,
                                          ToolCallPayload callPayload) {
        ToolDefinition tool = registry.lookup(call.name()).orElse(null);
        if (tool == null) {
            // 模型编造工具名是常态，这是“正常结果”而不是异常
            return ToolExecutionResult.fail(
                    "工具不存在: " + call.name() + "。可用工具: " + availableNames(), "TOOL_NOT_FOUND");
        }

        Map<String, Object> args;
        try {
            args = parseArguments(call.arguments());
        } catch (Exception e) {
            return ToolExecutionResult.fail(
                    "参数不是合法 JSON object: " + e.getMessage(), "INVALID_ARGS");
        }

        // ── 1. PRE Hook：自动化规则拦截（比问人便宜，所以放前面）──────────
        HookOutcome hook = runHook(HookEvent.tool(HookPoint.PRE_TOOL_USE, call.name(), args));
        if (hook.blocked()) {
            return ToolExecutionResult.fail(
                    "工具 " + call.name() + " 被 Hook 拦截：" + hook.reason(), "HOOK_BLOCKED");
        }

        // ── 2. 审批门禁：可能在这里阻塞等人工裁决 ────────────────────────
        if (approvalGate.requiresApproval(call.name())) {
            // 先发信号再阻塞，否则前端只看到“卡片挂住”
            notify.onApprovalRequired(callPayload);
        }
        if (approvalGate.check(call.name(), args) == RuntimeApprovalGate.Decision.DENY) {
            return ToolExecutionResult.fail(
                    "工具 " + call.name() + " 需要人工审批，已被拒绝（未执行）", "APPROVAL_DENIED");
        }

        // ── 3. 真正执行 ─────────────────────────────────────────────────
        Future<ToolExecutionResult> future = WORKER.submit(() -> tool.execute(args));
        ToolExecutionResult result;
        try {
            result = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            if (result == null) {
                result = ToolExecutionResult.fail("工具返回 null", "TOOL_ERROR");
            }
        } catch (TimeoutException e) {
            future.cancel(true);
            result = ToolExecutionResult.fail(
                    "工具执行超时（" + timeoutMs + "ms）: " + call.name(), "TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            result = ToolExecutionResult.fail("工具执行被中断: " + call.name(), "INTERRUPTED");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String message = cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
            result = ToolExecutionResult.fail("工具执行异常: " + message, "TOOL_ERROR");
        }

        // ── 4. POST Hook：只观察，不改变结果 ────────────────────────────
        runHook(HookEvent.toolResult(call.name(), args, textOf(result.content()), result.error()));
        return result;
    }

    /** Hook 没装配时直接放行；Hook 自己的异常在 {@link HookService} 里已按拦截处理。 */
    private HookOutcome runHook(HookEvent event) {
        HookService hooks = this.hookService;
        if (hooks == null) {
            return HookOutcome.allow();
        }
        return hooks.run(event);
    }

    private Map<String, Object> parseArguments(String arguments) throws Exception {
        if (arguments == null || arguments.isBlank()) {
            return Map.of();
        }
        Map<String, Object> parsed = objectMapper.readValue(
                arguments, new TypeReference<Map<String, Object>>() { });
        return parsed != null ? parsed : Map.of();
    }

    private String availableNames() {
        return registry.all().stream().map(ToolDefinition::name).sorted().toList().toString();
    }

    private static String textOf(List<ContentBlock> content) {
        StringBuilder text = new StringBuilder();
        for (ContentBlock block : content) {
            if (block instanceof TextBlock textBlock) {
                text.append(textBlock.text());
            }
        }
        return text.toString();
    }
}
