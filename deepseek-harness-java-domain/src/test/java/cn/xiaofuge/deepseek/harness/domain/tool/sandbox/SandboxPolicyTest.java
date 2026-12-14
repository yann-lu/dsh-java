package cn.xiaofuge.deepseek.harness.domain.tool.sandbox;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 沙箱边界的四条判定。
 *
 * <p>重点验证两件事：越界必须拒绝，<b>不越界不能被误伤</b>。
 * 后者更重要——一个把 {@code cd /tmp} 当成 {@code cd /} 的策略，比没有策略更烦人。</p>
 */
class SandboxPolicyTest {

    @Test
    void readOnly_deniesAnyWriteAndAnyShell(@TempDir Path cwd) {
        SandboxPolicy policy = SandboxPolicy.of(cwd, SandboxMode.READ_ONLY);

        assertNotNull(policy.denyWrite(cwd.resolve("a.txt")), "只读模式下工作区内也不许写");
        assertNotNull(policy.denyShell("ls", cwd), "shell 一律拒绝：它必然可能产生副作用");
    }

    @Test
    void workspaceWrite_allowsInside_deniesOutside(@TempDir Path cwd) {
        SandboxPolicy policy = SandboxPolicy.of(cwd, SandboxMode.WORKSPACE_WRITE);

        assertNull(policy.denyWrite(cwd.resolve("sub/a.txt")), "工作区内写应放行");
        assertNotNull(policy.denyWrite(Path.of("/etc/passwd")), "工作区外写应拒绝");
    }

    @Test
    void workspaceWrite_deniesCdRoot_butAllowsTmpUnderRoot(@TempDir Path cwd) {
        SandboxPolicy policy = SandboxPolicy.of(cwd, SandboxMode.WORKSPACE_WRITE);

        assertNotNull(policy.denyShell("cd / && ls", cwd), "切到根目录必须拒绝");
        assertNotNull(policy.denyShell("sudo ls", cwd), "提权必须拒绝");
        assertNull(policy.denyShell("cd " + cwd.toAbsolutePath() + " && ls", cwd),
                "切到工作区内的目录不该被误伤");
        assertNull(policy.denyShell("echo hi", cwd));
    }

    @Test
    void workspaceWrite_deniesShellCwdOutsideRoot(@TempDir Path cwd) {
        SandboxPolicy policy = SandboxPolicy.of(cwd, SandboxMode.WORKSPACE_WRITE);

        String denied = policy.denyShell("ls", Path.of("/"));
        assertNotNull(denied, "执行目录在根上，即使命令无害也必须拒绝");
        assertTrue(denied.contains("越界"), denied);
    }

    @Test
    void dangerFullAccess_allowsEverything() {
        SandboxPolicy policy = new SandboxPolicy(SandboxMode.DANGER_FULL_ACCESS, java.util.List.of());

        assertNull(policy.denyWrite(Path.of("/etc/passwd")));
        assertNull(policy.denyShell("cd / && ls", Path.of("/")));
    }

    @Test
    void unknownModeFallsBackToReadOnly() {
        // 配置写错时按最严处理，而不是按最宽
        assertTrue(SandboxMode.from("WHAT_IS_THIS") == SandboxMode.READ_ONLY);
    }
}
