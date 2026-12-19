package cn.xiaofuge.deepseek.harness.infrastructure.adapter.terminal;

import cn.xiaofuge.deepseek.harness.domain.terminal.adapter.port.ITerminalPort;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalReadResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSendResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSessionSnapshotVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSessionStatus;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 本地终端端口实现：为每个会话维护一个常驻 shell 进程。
 * <p>
 * 会话状态（cd / export / 进程内变量）跨命令保留，天然是有状态的；
 * 输出写进一个有上限的缓冲区，读取时只取尾部 maxChars，避免内存无限增长。
 *
 * @author luyan
 */
public class LocalTerminalPort implements ITerminalPort {

    private static final int MAX_BUFFER_CHARS = 60_000;
    private static final int TAIL_MESSAGE_CHARS = 300;

    private final Path defaultCwd;
    private final Map<String, TerminalSessionRuntime> sessions = new ConcurrentHashMap<>();
    private final AtomicInteger idCounter = new AtomicInteger(0);

    public LocalTerminalPort(String defaultCwd) {
        this.defaultCwd = normalizeCwd(defaultCwd);
    }

    @Override
    public TerminalSessionSnapshotVO open(String name, String cwd) {
        String sessionId = "term-" + idCounter.incrementAndGet() + "-" + UUID.randomUUID().toString().substring(0, 6);
        String sessionName = name == null || name.isBlank() ? "terminal" : name.trim();
        Path workDir = cwd == null || cwd.isBlank() ? defaultCwd : normalizeCwd(cwd);
        if (!Files.isDirectory(workDir)) {
            throw new IllegalArgumentException("终端工作目录不存在: " + workDir);
        }
        TerminalSessionRuntime runtime = new TerminalSessionRuntime(sessionId, sessionName, workDir);
        try {
            runtime.start();
        } catch (IOException e) {
            throw new IllegalStateException("启动终端会话失败: " + e.getMessage(), e);
        }
        sessions.put(sessionId, runtime);
        return runtime.snapshot();
    }

    @Override
    public TerminalSendResultVO send(String sessionId, String command, long timeoutMs) {
        return requireSession(sessionId).send(command, timeoutMs);
    }

    @Override
    public TerminalReadResultVO read(String sessionId, int maxChars) {
        return requireSession(sessionId).read(maxChars);
    }

    @Override
    public TerminalSessionSnapshotVO close(String sessionId) {
        return requireSession(sessionId).close();
    }

    @Override
    public List<TerminalSessionSnapshotVO> list() {
        List<TerminalSessionSnapshotVO> result = new ArrayList<>();
        for (TerminalSessionRuntime runtime : sessions.values()) {
            result.add(runtime.snapshot());
        }
        result.sort((a, b) -> a.createdAt().compareTo(b.createdAt()));
        return result;
    }

    private TerminalSessionRuntime requireSession(String sessionId) {
        TerminalSessionRuntime runtime = sessions.get(sessionId);
        if (runtime == null) {
            throw new IllegalArgumentException("终端会话不存在: " + sessionId);
        }
        return runtime;
    }

    private static Path normalizeCwd(String cwd) {
        if (cwd == null || cwd.isBlank()) {
            return Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        }
        return Path.of(cwd).toAbsolutePath().normalize();
    }

    private static final class TerminalSessionRuntime {

        private final String sessionId;
        private final String name;
        private final Path cwd;
        private final Instant createdAt = Instant.now();
        private final StringBuilder buffer = new StringBuilder();
        private final Object lock = new Object();
        private final Object sendLock = new Object();
        private volatile Instant updatedAt = createdAt;
        private volatile Process process;
        private volatile BufferedWriter writer;
        private volatile TerminalSessionStatus status = TerminalSessionStatus.RUNNING;
        private volatile Integer exitCode;
        private volatile String lastMessage = "";

        private TerminalSessionRuntime(String sessionId, String name, Path cwd) {
            this.sessionId = sessionId;
            this.name = name;
            this.cwd = cwd;
        }

        private void start() throws IOException {
            ProcessBuilder builder = new ProcessBuilder(interactiveShell());
            builder.directory(cwd.toFile());
            builder.redirectErrorStream(true);
            Process started = builder.start();
            this.process = started;
            this.writer = new BufferedWriter(
                    new OutputStreamWriter(started.getOutputStream(), StandardCharsets.UTF_8));
            Thread reader = new Thread(() -> readLoop(started), "terminal-reader-" + sessionId);
            reader.setDaemon(true);
            reader.start();
        }

        private static String interactiveShell() {
            Path bash = Path.of("/bin/bash");
            return Files.isExecutable(bash) ? bash.toString() : "/bin/sh";
        }

        private void readLoop(Process started) {
            try (InputStream in = started.getInputStream()) {
                byte[] chunk = new byte[1024];
                int read;
                while ((read = in.read(chunk)) >= 0) {
                    String text = new String(chunk, 0, read, StandardCharsets.UTF_8);
                    synchronized (lock) {
                        buffer.append(text);
                        int overflow = buffer.length() - MAX_BUFFER_CHARS;
                        if (overflow > 0) {
                            buffer.delete(0, overflow);
                        }
                        lastMessage = tail(buffer.toString(), TAIL_MESSAGE_CHARS);
                        updatedAt = Instant.now();
                        lock.notifyAll();
                    }
                }
            } catch (IOException ignored) {
                // 进程结束时读取线程自然退出
            } finally {
                try {
                    int code = started.waitFor();
                    synchronized (lock) {
                        if (status == TerminalSessionStatus.RUNNING) {
                            status = TerminalSessionStatus.EXITED;
                        }
                        exitCode = code;
                        updatedAt = Instant.now();
                        lock.notifyAll();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        private TerminalSendResultVO send(String rawCommand, long timeoutMs) {
            synchronized (sendLock) {
                if (status != TerminalSessionStatus.RUNNING) {
                    throw new IllegalStateException("终端会话已结束: " + sessionId + " [" + status + "]");
                }
                String command = rawCommand.endsWith("\n") ? rawCommand.substring(0, rawCommand.length() - 1) : rawCommand;
                String marker = "__DSH_DONE_" + UUID.randomUUID().toString().replace("-", "") + "__";
                long startedAt = System.nanoTime();
                int startOffset;
                synchronized (lock) {
                    startOffset = buffer.length();
                }
                try {
                    writer.write(command);
                    writer.write('\n');
                    writer.write("echo " + marker);
                    writer.write('\n');
                    writer.flush();
                } catch (IOException e) {
                    throw new IllegalStateException("终端写入失败: " + e.getMessage(), e);
                }

                boolean completed = false;
                int markerIndex;
                long deadline = System.currentTimeMillis() + Math.max(100, timeoutMs);
                synchronized (lock) {
                    while (true) {
                        String current = buffer.substring(Math.min(startOffset, buffer.length()));
                        int index = current.indexOf(marker);
                        if (index >= 0) {
                            completed = true;
                            markerIndex = startOffset + index;
                            break;
                        }
                        long remaining = deadline - System.currentTimeMillis();
                        if (remaining <= 0 || status != TerminalSessionStatus.RUNNING) {
                            markerIndex = -1;
                            break;
                        }
                        try {
                            lock.wait(Math.min(remaining, 50));
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            markerIndex = -1;
                            break;
                        }
                    }
                }

                String output;
                boolean truncated = false;
                synchronized (lock) {
                    int from = Math.min(startOffset, buffer.length());
                    int to = markerIndex >= 0 ? markerIndex : buffer.length();
                    output = buffer.substring(from, Math.max(from, to));
                    if (markerIndex >= 0) {
                        int idx = buffer.indexOf(marker);
                        if (idx >= 0) {
                            int end = idx + marker.length();
                            if (end < buffer.length() && buffer.charAt(end) == '\r') {
                                end++;
                            }
                            if (end < buffer.length() && buffer.charAt(end) == '\n') {
                                end++;
                            }
                            buffer.delete(idx, end);
                            lastMessage = tail(buffer.toString(), TAIL_MESSAGE_CHARS);
                        }
                    }
                }
                output = stripTrailingNewlines(output);
                if (output.length() > MAX_BUFFER_CHARS) {
                    output = tail(output, MAX_BUFFER_CHARS);
                    truncated = true;
                }
                long durationMs = (System.nanoTime() - startedAt) / 1_000_000L;
                return new TerminalSendResultVO(
                        sessionId,
                        command,
                        output,
                        completed,
                        truncated,
                        status,
                        exitCode,
                        durationMs,
                        Instant.now());
            }
        }

        private TerminalReadResultVO read(int maxChars) {
            int limit = maxChars > 0 ? maxChars : 8_000;
            synchronized (lock) {
                String all = buffer.toString();
                boolean truncated = all.length() > limit;
                String content = truncated ? tail(all, limit) : all;
                return new TerminalReadResultVO(sessionId, content, truncated, status, exitCode);
            }
        }

        private TerminalSessionSnapshotVO snapshot() {
            synchronized (lock) {
                return new TerminalSessionSnapshotVO(
                        sessionId,
                        name,
                        cwd.toString(),
                        status,
                        createdAt,
                        updatedAt,
                        exitCode,
                        lastMessage,
                        buffer.length());
            }
        }

        private TerminalSessionSnapshotVO close() {
            synchronized (lock) {
                if (status == TerminalSessionStatus.RUNNING) {
                    status = TerminalSessionStatus.CLOSED;
                }
                updatedAt = Instant.now();
            }
            Process current = process;
            if (current != null && current.isAlive()) {
                current.descendants().forEach(ProcessHandle::destroyForcibly);
                current.destroyForcibly();
            }
            try {
                if (writer != null) {
                    writer.close();
                }
            } catch (IOException ignored) {
                // 进程已退出时关闭 writer 失败可忽略
            }
            return snapshot();
        }

        private static String stripTrailingNewlines(String value) {
            int end = value.length();
            while (end > 0 && (value.charAt(end - 1) == '\n' || value.charAt(end - 1) == '\r')) {
                end--;
            }
            return value.substring(0, end);
        }

        private static String tail(String value, int maxChars) {
            if (value == null) {
                return "";
            }
            if (value.length() <= maxChars) {
                return value;
            }
            return value.substring(value.length() - maxChars);
        }
    }
}
