package cn.xiaofuge.deepseek.harness.domain.tool.shell;

import java.nio.file.Path;

/**
 * 「在哪跑一条命令」的执行器端口。
 *
 * <p><b>这是本站保留的第二个可插拔缝</b>，而且是真有用的那种：
 * 现在只有 {@link LocalShellRunner}（本机进程）；将来接远程沙箱（E2B / 容器 / 云函数）
 * 时只要再写一个实现，{@code ShellExecuteTool} 和上面的策略一字不改。</p>
 *
 * <p>注意它<b>不负责审批和沙箱判定</b>——那些发生在工具里、在调用这个端口之前。
 * 端口只做一件事：把命令跑起来并如实返回结果。</p>
 *
 * @author luyan
 */
public interface ShellRunner {

    ShellResult run(String command, Path cwd, long timeoutMs);
}
