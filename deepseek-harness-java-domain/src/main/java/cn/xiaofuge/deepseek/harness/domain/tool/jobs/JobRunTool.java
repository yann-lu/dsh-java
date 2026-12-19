package cn.xiaofuge.deepseek.harness.domain.tool.jobs;

import cn.xiaofuge.deepseek.harness.domain.jobs.IJobRegistryService;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.entity.JobStart;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobKind;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobOutcome;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobSnapshot;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobStatus;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.tool.shell.ShellResult;
import cn.xiaofuge.deepseek.harness.domain.tool.shell.ShellRunner;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * {@code job_run} 工具：以后台任务方式执行 shell 命令（不阻塞当前回合）。
 *
 * @author luyan
 */
public class JobRunTool implements ToolDefinition {

    private static final long DEFAULT_TIMEOUT_MS = 30L * 60 * 1000;
    private static final int MAX_STORED_OUTPUT = 60_000;

    private final IJobRegistryService jobs;
    private final ShellRunner shellRunner;
    private final String sessionId;
    private final Path defaultCwd;

    public JobRunTool(IJobRegistryService jobs, ShellRunner shellRunner, String sessionId, String defaultCwd) {
        this.jobs = jobs;
        this.shellRunner = shellRunner;
        this.sessionId = sessionId;
        this.defaultCwd = Path.of(defaultCwd == null || defaultCwd.isBlank()
                ? System.getProperty("user.dir") : defaultCwd).toAbsolutePath().normalize();
    }

    @Override
    public String name() {
        return "job_run";
    }

    @Override
    public String description() {
        return "在后台异步执行一条 shell 命令，立即返回 job_id；用 job_output 查看输出、job_list 列出任务、job_kill 终止任务。";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of(
                        "command", Map.of("type", "string", "description", "后台执行的 shell 命令"),
                        "label", Map.of("type", "string", "description", "可选任务名称"),
                        "cwd", Map.of("type", "string", "description", "可选工作目录（需位于会话工作目录内）"),
                        "timeout_ms", Map.of("type", "integer", "description", "可选超时上限，默认 30 分钟")),
                "required", List.of("command"));
    }

    @Override
    @SuppressWarnings("unchecked")
    public ToolExecutionResult execute(Map<String, Object> args) {
        Map<String, Object> argMap = args == null ? Map.of() : args;
        String command = argMap.get("command") == null ? "" : String.valueOf(argMap.get("command")).trim();
        if (command.isEmpty()) {
            return ToolExecutionResult.fail("command 必填", "MISSING_PARAM");
        }
        String label = argMap.get("label") == null || String.valueOf(argMap.get("label")).isBlank()
                ? command : String.valueOf(argMap.get("label")).trim();
        long timeoutMs = argMap.get("timeout_ms") instanceof Number number
                ? number.longValue() : DEFAULT_TIMEOUT_MS;
        if (timeoutMs <= 0) {
            timeoutMs = DEFAULT_TIMEOUT_MS;
        }
        Path workDir;
        try {
            workDir = resolveCwd(argMap.get("cwd"));
        } catch (IllegalArgumentException e) {
            return ToolExecutionResult.fail(e.getMessage(), "SANDBOX_DENIED");
        }
        long effectiveTimeout = timeoutMs;
        try {
            JobSnapshot snapshot = jobs.start(new JobStart(JobKind.BASH, label, sessionId, () -> {
                ShellResult result = shellRunner.run(command, workDir, effectiveTimeout);
                String output = result.output() == null ? "" : result.output();
                if (output.length() > MAX_STORED_OUTPUT) {
                    output = output.substring(0, MAX_STORED_OUTPUT)
                            + "\n...(输出过长已截断，原始长度 " + result.output().length() + " 字符)";
                }
                JobStatus status = result.timedOut() ? JobStatus.FAILED
                        : (result.exitCode() == 0 ? JobStatus.COMPLETED : JobStatus.FAILED);
                String detail = result.timedOut()
                        ? "timeout after " + effectiveTimeout + "ms"
                        : "exitCode=" + result.exitCode();
                return new JobOutcome(status, detail, output);
            }));
            return ToolExecutionResult.ok("已启动后台任务 job_id=" + snapshot.id()
                    + " [" + snapshot.status() + "] label=" + snapshot.label()
                    + "\n用 job_output(job_id=\"" + snapshot.id() + "\") 查看输出。");
        } catch (RuntimeException e) {
            return ToolExecutionResult.fail("job_run 失败: " + e.getMessage(), "JOB_START_FAILED");
        }
    }

    private Path resolveCwd(Object rawCwd) {
        if (rawCwd == null || String.valueOf(rawCwd).isBlank()) {
            return defaultCwd;
        }
        Path candidate = Path.of(String.valueOf(rawCwd).trim());
        Path resolved = candidate.isAbsolute() ? candidate.normalize() : defaultCwd.resolve(candidate).normalize();
        if (!real(resolved).startsWith(real(defaultCwd))) {
            throw new IllegalArgumentException("cwd 越界：后台任务工作目录必须位于会话工作目录 "
                    + defaultCwd + " 内");
        }
        return resolved;
    }

    private static Path real(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }
}
