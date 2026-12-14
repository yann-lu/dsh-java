package cn.xiaofuge.deepseek.harness.domain.tool.hook;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Hook 合并规则：任何一个说拦就拦；handler 崩了按拦处理。
 */
class HookServiceTest {

    private static final HookEvent PRE =
            HookEvent.tool(HookPoint.PRE_TOOL_USE, "shell_execute", Map.of("command", "ls"));

    @Test
    void noHandlers_allowsEverything() {
        HookService hooks = new HookService();

        assertFalse(hooks.run(PRE).blocked());
        assertEquals(0, hooks.size());
    }

    @Test
    void anyBlockWins_evenIfOthersAllow() {
        HookService hooks = new HookService();
        hooks.register(event -> HookOutcome.allow());
        hooks.register(event -> HookOutcome.block("禁止 rm"));
        hooks.register(event -> HookOutcome.allow());

        HookOutcome outcome = hooks.run(PRE);
        assertTrue(outcome.blocked());
        assertEquals("禁止 rm", outcome.reason());
    }

    @Test
    void denyIsAlsoBlocked() {
        HookService hooks = new HookService();
        hooks.register(event -> HookOutcome.deny("越权"));

        assertTrue(hooks.run(PRE).blocked());
    }

    @Test
    void handlerException_failsClosed() {
        HookService hooks = new HookService();
        hooks.register(event -> {
            throw new IllegalStateException("配置坏了");
        });

        HookOutcome outcome = hooks.run(PRE);
        assertTrue(outcome.blocked(), "坏掉的 Hook 不能变成静默放行");
        assertTrue(outcome.reason().contains("配置坏了"));
    }

    @Test
    void unregisterRemovesHandler() {
        HookService hooks = new HookService();
        Runnable undo = hooks.register(event -> HookOutcome.block("x"));

        assertTrue(undo != null);
        undo.run();
        assertFalse(hooks.run(PRE).blocked());
    }

    @Test
    void postEventCarriesResultForAudit() {
        HookService hooks = new HookService();
        StringBuilder seen = new StringBuilder();
        hooks.register(event -> {
            if (event.point() == HookPoint.POST_TOOL_USE) {
                seen.append(event.toolName()).append('=').append(event.result());
            }
            return HookOutcome.allow();
        });

        hooks.run(HookEvent.toolResult("fs_write", Map.of(), "已写入 a.txt", false));

        assertEquals("fs_write=已写入 a.txt", seen.toString());
    }
}
