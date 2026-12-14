package cn.xiaofuge.deepseek.harness.domain.tool.shell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * 本机执行器：{@code /bin/sh -c <command>}。
 *
 * <p>三个细节：</p>
 * <ul>
 *   <li>{@code redirectErrorStream(true)}：stdout/stderr 合并。模型只关心「输出了什么」，
 *       分开两段反而增加它拼装的负担；</li>
 *   <li>先读输出再等结束：输出量大时，不读管道会把子进程写阻塞，waitFor 就永远等不到；</li>
 *   <li>超时 {@code destroyForcibly()}：普通 destroy 对忽略信号/卡在 IO 的进程无效。</li>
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
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new ShellResult(-1, output, true);
            }
            return new ShellResult(process.exitValue(), output, false);
        } catch (IOException e) {
            return new ShellResult(-1, "命令启动失败: " + e.getMessage(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ShellResult(-1, "命令执行被中断", false);
        }
    }
}
