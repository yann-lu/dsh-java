package cn.xiaofuge.deepseek.harness.domain.tool.service;

import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.ApprovalMode;
import cn.xiaofuge.deepseek.harness.domain.tool.service.RuntimeApprovalGate.Verdict;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 审批门禁的四条分支 + 三种模式。
 *
 * <p>最该记住的一条：没接 askHandler 时是 <b>DENY</b>，不是 ALLOW。
 * 配置错误必须往保守的方向倒。</p>
 */
class MatrixRuntimeApprovalGateTest {

    private static final PermissionMatrix MATRIX =
            PermissionMatrix.of(List.of("shell_execute"));

    @Test
    void toolNotInMatrix_isAllowedWithoutAsking() {
        AtomicInteger asked = new AtomicInteger();
        MatrixRuntimeApprovalGate gate = new MatrixRuntimeApprovalGate(MATRIX, "s-1", req -> {
            asked.incrementAndGet();
            return Verdict.ALLOW_ONCE;
        });

        assertFalse(gate.requiresApproval("fs_read"));
        assertEquals(RuntimeApprovalGate.Decision.ALLOW, gate.check("fs_read", Map.of()));
        assertEquals(0, asked.get(), "矩阵外的工具不该打扰人");
    }

    @Test
    void shellTool_requiresApproval_andAllowOncePasses() {
        MatrixRuntimeApprovalGate gate = new MatrixRuntimeApprovalGate(MATRIX, "s-1",
                req -> Verdict.ALLOW_ONCE);

        assertTrue(gate.requiresApproval("shell_execute"));
        assertEquals(RuntimeApprovalGate.Decision.ALLOW, gate.check("shell_execute", Map.of("command", "ls")));
        assertTrue(gate.requiresApproval("shell_execute"), "allow-once 只放行这一次");
    }

    @Test
    void allowSession_remembersPerGateInstance() {
        MatrixRuntimeApprovalGate gate = new MatrixRuntimeApprovalGate(MATRIX, "s-1",
                req -> Verdict.ALLOW_SESSION);
        MatrixRuntimeApprovalGate other = new MatrixRuntimeApprovalGate(MATRIX, "s-2",
                req -> Verdict.DENY);

        assertEquals(RuntimeApprovalGate.Decision.ALLOW, gate.check("shell_execute", Map.of()));
        assertFalse(gate.requiresApproval("shell_execute"), "本会话放行后不再问");
        assertTrue(other.requiresApproval("shell_execute"), "另一个会话不受影响");
    }

    @Test
    void denyVerdict_denies() {
        MatrixRuntimeApprovalGate gate = new MatrixRuntimeApprovalGate(MATRIX, "s-1",
                req -> Verdict.DENY);

        assertEquals(RuntimeApprovalGate.Decision.DENY, gate.check("shell_execute", Map.of()));
    }

    @Test
    void noAskHandler_failsClosed() {
        MatrixRuntimeApprovalGate gate = new MatrixRuntimeApprovalGate(MATRIX, "s-1", null);

        assertEquals(RuntimeApprovalGate.Decision.DENY, gate.check("shell_execute", Map.of()),
                "装配漏了 Broker 时宁可拒绝，不能静默放行");
    }

    @Test
    void approvalModes_bypassGate() {
        MatrixRuntimeApprovalGate gate = new MatrixRuntimeApprovalGate(MATRIX, "s-1",
                req -> Verdict.DENY);

        gate.setApprovalMode(ApprovalMode.AUTO_APPROVE);
        assertEquals(RuntimeApprovalGate.Decision.ALLOW, gate.check("shell_execute", Map.of()));

        gate.setApprovalMode(ApprovalMode.FULL_OPEN);
        assertFalse(gate.requiresApproval("shell_execute"));

        gate.setApprovalMode(ApprovalMode.REQUEST_APPROVAL);
        assertEquals(RuntimeApprovalGate.Decision.DENY, gate.check("shell_execute", Map.of()));
    }

    @Test
    void summarize_showsCommandNotToolName() {
        assertEquals("rm -rf build",
                MatrixRuntimeApprovalGate.summarize("shell_execute", Map.of("command", "rm -rf build")));
        assertEquals("a.txt",
                MatrixRuntimeApprovalGate.summarize("fs_write", Map.of("path", "a.txt")));
        assertEquals("shell_execute",
                MatrixRuntimeApprovalGate.summarize("shell_execute", Map.of()));
    }
}
