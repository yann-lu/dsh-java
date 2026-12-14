package cn.xiaofuge.deepseek.harness.domain.tool.shell;

/**
 * shell 执行结果。
 *
 * @param exitCode  退出码；<0 表示根本没跑起来（启动失败）
 * @param output    合并后的 stdout+stderr
 * @param timedOut  是否超时被强杀
 *
 * @author luyan
 */
public record ShellResult(int exitCode, String output, boolean timedOut) {

    public boolean ok() {
        return !timedOut && exitCode == 0;
    }
}
