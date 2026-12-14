package cn.xiaofuge.deepseek.harness.domain.tool.service;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ContentBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolCallBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolResultBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolCallPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolResultPayload;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ToolCallExecutor} 单元测试。
 *
 * <p>重点不是「happy path 能跑」，而是<b>四条失败路径都不抛异常</b>：
 * 工具不存在 / 参数非法 / 超时 / 工具内部报错，全部要变成 error=true 的结果回填给模型。</p>
 */
class ToolCallExecutorTest {

    /** 超时用例要跑得快，别用生产那 120s。 */
    private static final long TIMEOUT_MS = 300L;

    @Test
    void execute_normalTool_returnsContentAndRecordsEventsInOrder() {
        SessionLog session = new SessionLog("s-normal");
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        registry.register(tool("fs_read", args -> ToolExecutionResult.ok("文件内容: " + args.get("path"))));

        RecordingListener listener = new RecordingListener();
        ToolCallExecutor executor = new ToolCallExecutor(registry, session, TIMEOUT_MS);

        ToolResultBlock result = executor.execute(1, 1,
                new ToolCallBlock("call_1", "fs_read", "{\"path\":\"/tmp/a.txt\"}"), listener);

        assertFalse(result.isError());
        assertEquals("文件内容: /tmp/a.txt", textOf(result));

        // 事件顺序：ToolCall → ToolResult，seq 单调
        List<SessionEventType> types = session.events().stream().map(SessionEvent::type).toList();
        assertEquals(List.of(SessionEventType.TOOL_CALL, SessionEventType.TOOL_RESULT), types);

        SessionEvent.ToolResult recorded = (SessionEvent.ToolResult) session.events().get(1);
        ToolResultPayload payload = recorded.data();
        assertEquals("call_1", payload.callId());
        assertEquals("fs_read", payload.name());
        assertFalse(payload.error());
        assertTrue(payload.durationMs() >= 0, "耗时必须记下来，否则无法定位慢工具");

        // listener 也拿到同样两个相位（SSE step_break / tool_result 的来源）
        assertEquals(List.of("call", "result"), listener.phases);
        assertEquals("fs_read", listener.callPayload.name());
    }

    @Test
    void execute_unknownTool_returnsErrorInsteadOfThrowing() {
        SessionLog session = new SessionLog("s-unknown");
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        registry.register(tool("fs_read", args -> ToolExecutionResult.ok("x")));
        ToolCallExecutor executor = new ToolCallExecutor(registry, session, TIMEOUT_MS);

        // 关键：这里不能抛异常
        ToolResultBlock result = executor.execute(1, 1,
                new ToolCallBlock("call_x", "fs_delete_everything", "{}"), ToolLifecycleListener.NOOP);

        assertTrue(result.isError());
        String text = textOf(result);
        assertTrue(text.contains("工具不存在"), "错误信息要说明工具不存在: " + text);
        assertTrue(text.contains("fs_read"), "必须附上可用工具清单，模型才能自我纠正: " + text);

        // 失败同样要落账：ToolResult 的 error=true
        SessionEvent.ToolResult recorded = (SessionEvent.ToolResult) session.events().get(1);
        assertTrue(recorded.data().error());
    }

    @Test
    void execute_invalidJsonArguments_returnsInvalidArgs() {
        SessionLog session = new SessionLog("s-badjson");
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        // 用一个标志位证明工具体压根没被调用：解析失败必须在 lookup 之后、execute 之前就拦下
        boolean[] executed = {false};
        registry.register(tool("fs_read", args -> {
            executed[0] = true;
            return ToolExecutionResult.ok("不该被执行");
        }));
        ToolCallExecutor executor = new ToolCallExecutor(registry, session, TIMEOUT_MS);

        ToolResultBlock result = executor.execute(1, 1,
                new ToolCallBlock("call_y", "fs_read", "{\"path\": "), ToolLifecycleListener.NOOP);

        assertTrue(result.isError());
        assertTrue(textOf(result).contains("JSON"), "错误信息要说清是参数 JSON 的问题: " + textOf(result));
        assertFalse(executed[0], "参数没解析成功，工具体不能被执行");

        // 失败也要落账：ToolCall + ToolResult(error=true) 两条，账本才完整
        List<SessionEventType> types = session.events().stream().map(SessionEvent::type).toList();
        assertEquals(List.of(SessionEventType.TOOL_CALL, SessionEventType.TOOL_RESULT), types);
        assertTrue(((SessionEvent.ToolResult) session.events().get(1)).data().error());
    }

    @Test
    void execute_slowTool_timesOutWithoutBlockingForever() {
        SessionLog session = new SessionLog("s-timeout");
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        registry.register(tool("shell_execute", args -> {
            try {
                Thread.sleep(5_000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return ToolExecutionResult.ok("永远到不了");
        }));
        ToolCallExecutor executor = new ToolCallExecutor(registry, session, TIMEOUT_MS);

        long startedAt = System.currentTimeMillis();
        ToolResultBlock result = executor.execute(1, 1,
                new ToolCallBlock("call_z", "shell_execute", "{}"), ToolLifecycleListener.NOOP);
        long elapsed = System.currentTimeMillis() - startedAt;

        assertTrue(result.isError());
        assertTrue(textOf(result).contains("超时"), "应报超时: " + textOf(result));
        assertTrue(elapsed < 2_000L, "超时必须真的打断等待，实际耗时 " + elapsed + "ms");
    }

    @Test
    void execute_toolThrows_isConvertedToErrorResult() {
        SessionLog session = new SessionLog("s-throw");
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        registry.register(tool("fs_write", args -> {
            throw new IllegalStateException("磁盘满了");
        }));
        ToolCallExecutor executor = new ToolCallExecutor(registry, session, TIMEOUT_MS);

        ToolResultBlock result = executor.execute(1, 1,
                new ToolCallBlock("call_w", "fs_write", "{}"), ToolLifecycleListener.NOOP);

        assertTrue(result.isError(), "工具内部异常必须转成结果，不能炸掉会话");
        assertTrue(textOf(result).contains("磁盘满了"), "原始错误要透传，否则模型不知道发生了什么");
    }

    /** 最小工具桩：行为由函数决定，方便一个方法里造出四种失败。 */
    private static ToolDefinition tool(String name, Function<Map<String, Object>, ToolExecutionResult> behavior) {
        return new ToolDefinition() {
            @Override public String name() { return name; }

            @Override public String description() { return "描述-" + name; }

            @Override public Map<String, Object> parameters() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override public ToolExecutionResult execute(Map<String, Object> args) {
                return behavior.apply(args);
            }
        };
    }

    private static String textOf(ToolResultBlock block) {
        StringBuilder text = new StringBuilder();
        for (ContentBlock content : block.content()) {
            if (content instanceof TextBlock textBlock) {
                text.append(textBlock.text());
            }
        }
        return text.toString();
    }

    /** 记录 listener 收到哪些相位，用来验证 SSE 帧的来源。 */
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
