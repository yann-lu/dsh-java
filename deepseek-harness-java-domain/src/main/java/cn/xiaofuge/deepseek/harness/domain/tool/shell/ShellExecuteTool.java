package cn.xiaofuge.deepseek.harness.domain.tool.shell;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.tool.sandbox.SandboxMode;
import cn.xiaofuge.deepseek.harness.domain.tool.sandbox.SandboxPolicy;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 执行 shell 命令，返回 stdout / stderr / exitCode。
 *
 * <p>它是第 06 站「三层防线」的汇合点，顺序不能换：</p>
 * <ol>
 *   <li><b>沙箱</b>（空间）：cwd 必须在可写根内，命令里不能出现 {@code cd /}、{@code sudo} 这类越界操作；</li>
 *   <li><b>危险命令守卫</b>（内容）：{@code rm -rf /}、写块设备、fork 炸弹——审批通过了也拦；</li>
 *   <li><b>真正执行</b>：交给 {@link ShellRunner}，本机实现见 {@link LocalShellRunner}。</li>
 * </ol>
 *
 * <p>审批不在这里——审批发生在 {@code ToolCallExecutor}，因为它要能看到「挂起/放行/拒绝」
 * 并把它翻译成会话事件；工具本身只负责「被调用时该不该跑、怎么跑」。</p>
 *
 * <p>非 0 退出码按失败返回，但完整输出仍会回填——模型需要看到报错才能自救。</p>
 *
 * @author luyan
 */
public class ShellExecuteTool implements ToolDefinition {

    /** 命令本身的硬上限；外层执行器还有一层超时，这层是防止子进程永久卡死。 */
    private static final long HARD_LIMIT_MS = 120_000L;

    private final Path cwd;
    private final SandboxPolicy sandbox;
    private final ShellRunner runner;
    private final DangerousCommandGuard guard;

    /** 便捷构造：工作区写模式 + 本机执行 + 默认黑名单（单测/嵌入式用）。 */
    public ShellExecuteTool(Path cwd) {
        this(cwd, SandboxPolicy.of(cwd, SandboxMode.WORKSPACE_WRITE),
                new LocalShellRunner(), new DangerousCommandGuard());
    }

    public ShellExecuteTool(Path cwd, SandboxPolicy sandbox, ShellRunner runner, DangerousCommandGuard guard) {
        this.cwd = cwd.toAbsolutePath().normalize();
        this.sandbox = sandbox;
        this.runner = runner;
        this.guard = guard == null ? new DangerousCommandGuard() : guard;
    }

    @Override
    public String name() {
        return "shell_execute";
    }

    @Override
    public String description() {
        return "在本机 shell 中执行一条命令，返回输出与退出码。查目录、跑脚本、看环境时用它。";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "command", Map.of("type", "string", "description", "要执行的 shell 命令"),
                        "cwd", Map.of("type", "string", "description", "可选，执行目录；默认会话工作目录")),
                "required", List.of("command"));
    }

    @Override
    public ToolExecutionResult execute(Map<String, Object> args) {
        Object rawCommand = args.get("command");
        if (rawCommand == null || rawCommand.toString().isBlank()) {
            return ToolExecutionResult.fail("缺少参数 command", "INVALID_ARGS");
        }
        String command = rawCommand.toString();
        Path workDir = resolveDir(args.get("cwd"));

        String sandboxDenied = sandbox.denyShell(command, workDir);
        if (sandboxDenied != null) {
            return ToolExecutionResult.fail(sandboxDenied, "SANDBOX_DENIED");
        }
        String dangerous = guard.check(command);
        if (dangerous != null) {
            return ToolExecutionResult.fail(dangerous, "DANGEROUS_COMMAND");
        }

        ShellResult result = runner.run(command, workDir, HARD_LIMIT_MS);
        if (result.timedOut()) {
            return ToolExecutionResult.fail(
                    "命令执行时间超过 " + HARD_LIMIT_MS + "ms，已强制终止", "SHELL_TIMEOUT");
        }
        if (result.exitCode() < 0) {
            return ToolExecutionResult.fail(result.output(), "SHELL_START_ERROR");
        }
        String body = "exitCode=" + result.exitCode() + "\n" + result.output();
        return result.ok()
                ? ToolExecutionResult.ok(body)
                : ToolExecutionResult.fail(body, "SHELL_EXIT_CODE");
    }

    private Path resolveDir(Object rawCwd) {
        if (rawCwd == null || rawCwd.toString().isBlank()) {
            return cwd;
        }
        Path candidate = Path.of(rawCwd.toString());
        return candidate.isAbsolute() ? candidate.normalize() : cwd.resolve(candidate).normalize();
    }
}
