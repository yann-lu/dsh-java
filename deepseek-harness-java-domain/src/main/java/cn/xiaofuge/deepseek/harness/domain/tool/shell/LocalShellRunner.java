package cn.xiaofuge.deepseek.harness.domain.tool.shell;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * 本机执行器：{@code /bin/sh -c <command>}。
 *
 * <p>几个细节：</p>
 * <ul>
 *   <li>{@code redirectErrorStream(true)}：stdout/stderr 合并；</li>
 *   <li>输出由独立线程持续读取，主线程等 {@code waitFor(timeout)}，避免管道写满把子进程卡死；</li>
 *   <li>超时、线程被中断都会强杀整个进程树（含子进程），不留孤儿进程。</li>
 * </ul>
 *
 * @author luyan
 */
public class LocalShellRunner implements ShellRunner {

    @Override
    public ShellResult run(String command, Path cwd, long timeoutMs) {
        ProcessBuilder builder = new ProcessBuilder("/bin/sh", "-c", command);
        builder.directory(cwd.toFile());
        builder.redirectErrorStream(true);
        try {
            Process process = builder.start();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                try (InputStream in = process.getInputStream()) {
                    in.transferTo(output);
                } catch (IOException ignored) {
                    // 进程被强杀时读取线程自然结束
                }
            }, "shell-output-reader");
            reader.setDaemon(true);
            reader.start();

            boolean finished;
            try {
                finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                killTree(process);
                Thread.currentThread().interrupt();
                reader.join(500);
                return new ShellResult(-1, text(output) + "\n命令执行被中断", false);
            }
            if (!finished) {
                killTree(process);
                reader.join(500);
                return new ShellResult(-1, text(output), true);
            }
            reader.join(1_000);
            return new ShellResult(process.exitValue(), text(output), false);
        } catch (IOException e) {
            return new ShellResult(-1, "命令启动失败: " + e.getMessage(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ShellResult(-1, "命令执行被中断", false);
        }
    }

    private static void killTree(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    private static String text(ByteArrayOutputStream output) {
        synchronized (output) {
            return output.toString(StandardCharsets.UTF_8);
        }
    }
}
