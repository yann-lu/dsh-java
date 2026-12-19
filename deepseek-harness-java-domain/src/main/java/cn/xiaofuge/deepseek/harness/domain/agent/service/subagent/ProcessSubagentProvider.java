package cn.xiaofuge.deepseek.harness.domain.agent.service.subagent;

import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 外部 CLI 子 Agent 提供方基类：按命令模板启动进程、超时强杀进程树、输出截断。
 */
public abstract class ProcessSubagentProvider implements SubagentProvider {

    private final String name;
    private final String command;
    private final List<String> fixedArgs;
    private final long defaultTimeoutMs;

    protected ProcessSubagentProvider(String name, String command, List<String> fixedArgs, long defaultTimeoutMs) {
        this.name = name;
        this.command = command;
        this.fixedArgs = fixedArgs == null ? List.of() : List.copyOf(fixedArgs);
        this.defaultTimeoutMs = defaultTimeoutMs;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public boolean available() {
        if (command == null || command.isBlank()) {
            return false;
        }
        if (command.contains("/")) {
            return java.nio.file.Files.isExecutable(java.nio.file.Path.of(command));
        }
        String path = System.getenv("PATH");
        if (path == null) {
            return false;
        }
        for (String dir : path.split(java.io.File.pathSeparator)) {
            try {
                if (java.nio.file.Files.isExecutable(java.nio.file.Path.of(dir, command))) {
                    return true;
                }
            } catch (RuntimeException ignored) {
            }
        }
        return false;
    }

    @Override
    public SubagentResult execute(SubagentRequest request) {
        long startedAt = System.currentTimeMillis();
        if (!available()) {
            return new SubagentResult(name, "", false, "provider 未配置命令: " + name, 0);
        }
        String prompt = request == null || request.prompt() == null ? "" : request.prompt();
        if (prompt.isBlank()) {
            return new SubagentResult(name, "", false, "prompt 不能为空", 0);
        }
        long timeoutMs = request.timeoutSeconds() != null && request.timeoutSeconds() > 0
                ? request.timeoutSeconds() * 1000L : defaultTimeoutMs;
        List<String> cmd = new ArrayList<>();
        cmd.add(command);
        cmd.addAll(fixedArgs);
        cmd.add(prompt);
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(cmd);
            builder.redirectErrorStream(true);
            if (request.cwd() != null && !request.cwd().isBlank()) {
                builder.directory(Path.of(request.cwd()).toFile());
            }
            process = builder.start();
            InputStream in = process.getInputStream();
            final Process started = process;
            Thread reader = new Thread(() -> {
                try {
                    in.transferTo(java.io.ByteArrayOutputStream.nullOutputStream());
                } catch (IOException ignored) {
                }
            });
            // 简单异步收集输出
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            Thread collector = new Thread(() -> {
                try (InputStream stream = in) {
                    stream.transferTo(output);
                } catch (IOException ignored) {
                }
            }, "subagent-output-" + name);
            collector.setDaemon(true);
            collector.start();
            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                collector.join(500);
                return new SubagentResult(name, "", false,
                        "子 Agent 超时（" + timeoutMs + "ms）并已终止", System.currentTimeMillis() - startedAt);
            }
            collector.join(1000);
            String text = output.toString(StandardCharsets.UTF_8);
            if (process.exitValue() != 0) {
                return new SubagentResult(name, truncate(text), false,
                        "子 Agent 退出码 " + process.exitValue(), System.currentTimeMillis() - startedAt);
            }
            return new SubagentResult(name, truncate(text), true, null, System.currentTimeMillis() - startedAt);
        } catch (Exception e) {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
            return new SubagentResult(name, "", false,
                    e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(),
                    System.currentTimeMillis() - startedAt);
        }
    }

    private static String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= SpawnInProcessProvider.MAX_OUTPUT_CHARS
                ? text
                : text.substring(0, SpawnInProcessProvider.MAX_OUTPUT_CHARS) + "\n...(subagent 输出过长已截断)";
    }
}
