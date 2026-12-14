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
 * <p>四件事，严格按这个顺序：</p>
 * <ol>
 *   <li>记 {@code ToolCall} 事件 + 通知 listener（界面先出卡片）</li>
 *   <li>解析 arguments 字符串 → Map</li>
 *   <li>按 name 找工具 → 在带超时的线程里执行</li>
 *   <li>记 {@code ToolResult} 事件 + 通知 listener，返回 {@link ToolResultBlock}</li>
 * </ol>
 *
 * <p><b>关键：任何一步失败都不抛异常。</b>工具不存在、参数非法、超时、工具内部报错，
 * 全部打包成一条 error=true 的结果回填给模型，让模型自己调整下一轮。
 * 抛异常会把整个会话炸掉，而模型的幻觉工具名是常态。</p>
 *
 * <p>简化说明：原版有 {@code ToolArgumentsParser} 端口 + Hook 链 + 并行调度；
 * 这里直连 Jackson，串行执行。</p>
 *
 * @author luyan
 */
public class ToolCallExecutor {

    private final ToolRegistry registry;
    private final SessionLog session;
    private final ObjectMapper objectMapper;
    private final ExecutorService worker;
    private final long timeoutMs;

    public ToolCallExecutor(ToolRegistry registry, SessionLog session, long timeoutMs) {
        this.registry = registry;
        this.session = session;
        this.objectMapper = new ObjectMapper();
        this.timeoutMs = timeoutMs;
        this.worker = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "tool-executor");
            thread.setDaemon(true);
            return thread;
        });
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
        ToolExecutionResult result = runSafely(call);
        long durationMs = System.currentTimeMillis() - startedAt;

        String content = textOf(result.content());
        session.append(SessionEventFactory.toolResult(
                turn, step, call.id(), call.name(), result.error(), content, durationMs));
        notify.onResult(new ToolResultPayload(
                turn, step, call.id(), call.name(), result.error(), content, durationMs));

        return new ToolResultBlock(call.id(), result.content(), result.error());
    }

    /** 查找 + 解析 + 带超时执行；所有失败都转成 error 结果。 */
    private ToolExecutionResult runSafely(ToolCallBlock call) {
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

        Future<ToolExecutionResult> future = worker.submit(() -> tool.execute(args));
        try {
            ToolExecutionResult result = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            return result != null ? result
                    : ToolExecutionResult.fail("工具返回 null", "TOOL_ERROR");
        } catch (TimeoutException e) {
            future.cancel(true);
            return ToolExecutionResult.fail(
                    "工具执行超时（" + timeoutMs + "ms）: " + call.name(), "TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            return ToolExecutionResult.fail("工具执行被中断: " + call.name(), "INTERRUPTED");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String message = cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
            return ToolExecutionResult.fail("工具执行异常: " + message, "TOOL_ERROR");
        }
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
