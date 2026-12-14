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
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookOutcome;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookPoint;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookService;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 执行器与三道闸的接线：审批拒绝 / Hook 拦截 / 挂起信号 / 顺序。
 *
 * <p>每个用例都盯同一件事：<b>被拦下的调用，工具体一次都不能执行</b>，
 * 但 ToolResult 必须照样落账——否则会话回放里会出现「有调用没结果」的断点。</p>
 */
class ToolCallExecutorGuardTest {

    private static final long TIMEOUT_MS = 1_000L;

    @Test
    void approvalDenied_toolNeverRuns_butResultIsRecorded() {
        AtomicBoolean executed = new AtomicBoolean();
        SessionLog session = new SessionLog("s-approval-deny");
        ToolCallExecutor executor = executorForBoth(session, executed);
        executor.setApprovalGate(new RuntimeApprovalGate() {
            @Override
            public RuntimeApprovalGate.Decision check(String toolName, Map<String, Object> args) {
                return RuntimeApprovalGate.Decision.DENY;
            }

            @Override
            public boolean requiresApproval(String toolName) {
                return true;
            }
        });

        RecordingListener listener = new RecordingListener();
        ToolResultBlock result = executor.execute(1, 1, call("shell_execute", "{\"command\":\"ls\"}"), listener);

        assertTrue(result.isError());
        assertTrue(textOf(result).contains("审批"), textOf(result));
        assertFalse(executed.get(), "被拒绝的工具不能执行");

        List<SessionEventType> types = session.events().stream().map(SessionEvent::type).toList();
        assertEquals(List.of(SessionEventType.TOOL_CALL, SessionEventType.TOOL_RESULT), types);
        assertTrue(((SessionEvent.ToolResult) session.events().get(1)).data().error());

        assertEquals(1, listener.approvalSignals, "阻塞前必须先发 requires_approval 信号");
    }

    @Test
    void preHookBlock_skipsTool_andNeverAsksHuman() {
        AtomicBoolean executed = new AtomicBoolean();
        AtomicInteger asked = new AtomicInteger();
        SessionLog session = new SessionLog("s-hook-block");
        ToolCallExecutor executor = executorForBoth(session, executed);
        executor.setApprovalGate((toolName, args) -> {
            asked.incrementAndGet();
            return RuntimeApprovalGate.Decision.ALLOW;
        });
        HookService hooks = new HookService();
        hooks.register(event -> event.point() == HookPoint.PRE_TOOL_USE
                ? HookOutcome.block("禁止执行 shell")
                : HookOutcome.allow());
        executor.setHookService(hooks);

        ToolResultBlock result = executor.execute(1, 1, call("shell_execute", "{\"command\":\"ls\"}"),
                ToolLifecycleListener.NOOP);

        assertTrue(result.isError());
        assertTrue(textOf(result).contains("Hook"), textOf(result));
        assertFalse(executed.get());
        assertEquals(0, asked.get(), "Hook 已经拦了，不该再打扰人审批");
    }

    @Test
    void allowedCall_runsTool_andPostHookSeesResult() {
        AtomicBoolean executed = new AtomicBoolean();
        SessionLog session = new SessionLog("s-post");
        ToolCallExecutor executor = executor(session, executed);
        List<String> postSeen = new ArrayList<>();
        HookService hooks = new HookService();
        hooks.register(event -> {
            if (event.point() == HookPoint.POST_TOOL_USE) {
                postSeen.add(event.result());
            }
            return HookOutcome.allow();
        });
        executor.setHookService(hooks);

        ToolResultBlock result = executor.execute(1, 1, call("fs_write", "{}"), ToolLifecycleListener.NOOP);

        assertFalse(result.isError());
        assertTrue(executed.get());
        assertEquals(List.of("写得不错"), postSeen, "POST Hook 只观察，拿到的是最终结果");
    }

    // ── 脚手架 ───────────────────────────────────────────────────

    private static ToolCallExecutor executor(SessionLog session, AtomicBoolean executed) {
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        registry.register(tool("fs_write", "写得不错", executed));
        return new ToolCallExecutor(registry, session, TIMEOUT_MS);
    }

    /** 执行器按名字查工具，所以桩要同时挂两个名字：shell 的用例和 fs 的用例各查各的。 */
    private static ToolCallExecutor executorForBoth(SessionLog session, AtomicBoolean executed) {
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        registry.register(tool("fs_write", "写得不错", executed));
        registry.register(tool("shell_execute", "跑完了", executed));
        return new ToolCallExecutor(registry, session, TIMEOUT_MS);
    }

    private static ToolDefinition tool(String name, String reply, AtomicBoolean executed) {
        return new ToolDefinition() {
            @Override public String name() { return name; }

            @Override public String description() { return "桩"; }

            @Override public Map<String, Object> parameters() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override public ToolExecutionResult execute(Map<String, Object> args) {
                executed.set(true);
                return ToolExecutionResult.ok(reply);
            }
        };
    }

    private static ToolCallBlock call(String name, String arguments) {
        return new ToolCallBlock("call_1", name, arguments);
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

    private static final class RecordingListener implements ToolLifecycleListener {
        int approvalSignals;

        @Override public void onCall(ToolCallPayload payload) { }

        @Override public void onApprovalRequired(ToolCallPayload payload) {
            approvalSignals++;
        }

        @Override public void onResult(ToolResultPayload payload) { }
    }
}
