package cn.xiaofuge.deepseek.harness.domain.tool.shell;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 执行 shell 命令，返回 stdout / stderr / exitCode。
 *
 * <p>非 0 退出码按失败返回，但完整输出仍会回填——模型需要看到报错才能自救。</p>
 *
 * <p>简化说明：原版把执行器抽成 {@code IShellExecutor} 端口（本地/沙箱/审批三套实现），
 * 这里直接 {@code ProcessBuilder}。超时由上层 {@code ToolCallExecutor} 统一控制，
 * 这里只给命令本身一个硬上限，防止子进程永久卡死。</p>
 *
 * @author luyan
 */
public class ShellExecuteTool implements ToolDefinition {

    private static final long HARD_LIMIT_MS = 120_000L;

    private final Path cwd;

    public ShellExecuteTool(Path cwd) {
        this.cwd = cwd.toAbsolutePath().normalize();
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
        Path workDir = resolveDir(args.get("cwd"));
        ProcessBuilder builder = new ProcessBuilder("/bin/sh", "-c", rawCommand.toString());
        builder.directory(workDir.toFile());
        builder.redirectErrorStream(true);

        try {
            Process process = builder.start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            boolean finished = process.waitFor(HARD_LIMIT_MS, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                return ToolExecutionResult.fail("命令执行时间超过 " + HARD_LIMIT_MS + "ms，已强制终止", "SHELL_TIMEOUT");
            }
            int exitCode = process.exitValue();
            String body = "exitCode=" + exitCode + "\n" + output;
            return exitCode == 0
                    ? ToolExecutionResult.ok(body)
                    : ToolExecutionResult.fail(body, "SHELL_EXIT_CODE");
        } catch (IOException e) {
            return ToolExecutionResult.fail("命令启动失败: " + e.getMessage(), "SHELL_START_ERROR");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolExecutionResult.fail("命令执行被中断", "INTERRUPTED");
        }
    }

    private Path resolveDir(Object rawCwd) {
        if (rawCwd == null || rawCwd.toString().isBlank()) {
            return cwd;
        }
        Path candidate = Path.of(rawCwd.toString());
        return candidate.isAbsolute() ? candidate.normalize() : cwd.resolve(candidate).normalize();
    }
}
