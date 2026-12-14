package cn.xiaofuge.deepseek.harness.domain.tool.sandbox;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 沙箱策略：判断「这次动作越没越界」，越界就返回一句人话，没越界返回 null。
 *
 * <p><b>为什么是一个 record 而不是「策略服务 + 端口 + 三套实现」</b>：策略本身只是
 * 「模式 + 可写根」两样数据，判定是十行 if。做成服务层除了多几个文件，不会多出任何能力；
 * 真正需要可插拔的是「谁来执行命令」（{@link cn.xiaofuge.deepseek.harness.domain.tool.shell.ShellRunner}），
 * 那是另一回事。</p>
 *
 * <p><b>它管空间，不管内容</b>：{@code cd /}、{@code > /etc/passwd} 这类「越界路径」
 * 属于空间边界；{@code rm -rf /} 属于内容危险，由 {@code DangerousCommandGuard} 管。
 * 两层互补，缺一层都能绕。</p>
 *
 * <p><b>已知局限（要能讲出来）</b>：路径比较用 {@code normalize()} 而不是 {@code toRealPath()}，
 * 所以符号链接能绕过基于前缀的判断；文本级黑名单也一定可以被拼接混淆绕过。
 * 真正的隔离必须靠容器/虚拟机，这里做的是「防手滑 + 防模型乱来」这一层。</p>
 *
 * @author luyan
 */
public record SandboxPolicy(SandboxMode mode, List<Path> writableRoots) {

    /**
     * 工作区写模式下禁止出现的命令片段。
     *
     * <p>全部用正则而不是 {@code contains("cd /")}——后者会把 {@code cd /tmp} 也拦掉，
     * 正常操作被误伤比漏拦更让人抓狂。</p>
     */
    private static final List<Pattern> ESCAPE_PATTERNS = List.of(
            // 切换到家目录/根目录
            Pattern.compile("(^|[;&|]\\s*)cd\\s+(/|~|\\$HOME)(\\s|$|;|&|\\|)"),
            // 提权
            Pattern.compile("(^|[;&|]\\s*)(sudo|doas)\\s"),
            // 挂载 / 切换根
            Pattern.compile("(^|[;&|]\\s*)(mount|umount|chroot|nsenter|pivot_root)\\s"),
            // 重定向写系统目录
            Pattern.compile(">\\s*/(etc|boot|bin|sbin|usr|System|Windows)/")
    );

    public SandboxPolicy {
        mode = mode == null ? SandboxMode.WORKSPACE_WRITE : mode;
        writableRoots = writableRoots == null ? List.of()
                : writableRoots.stream().map(p -> p.toAbsolutePath().normalize()).toList();
    }

    /** 以会话 cwd 为唯一可写根建策略。 */
    public static SandboxPolicy of(Path cwd, SandboxMode mode) {
        return new SandboxPolicy(mode, cwd == null ? List.of() : List.of(cwd));
    }

    /**
     * 写文件前调用。
     *
     * @return null 表示允许；否则是给模型看的拒绝原因
     */
    public String denyWrite(Path target) {
        return switch (mode) {
            case READ_ONLY -> "[sandbox] 当前为只读模式，禁止写文件: " + target;
            case WORKSPACE_WRITE -> withinRoots(target) ? null
                    : "[sandbox] 写入越界: " + target + " 不在可写根 " + writableRoots + " 之内";
            case DANGER_FULL_ACCESS -> null;
        };
    }

    /**
     * 执行 shell 前调用。
     *
     * @param command 原始命令文本
     * @param cwd     命令将在哪个目录下执行
     * @return null 表示允许；否则是拒绝原因
     */
    public String denyShell(String command, Path cwd) {
        if (mode == SandboxMode.DANGER_FULL_ACCESS) {
            return null;
        }
        if (mode == SandboxMode.READ_ONLY) {
            return "[sandbox] 当前为只读模式，shell 可能产生副作用，拒绝执行";
        }
        Path workDir = cwd == null ? writableRoots.stream().findFirst().orElse(null) : cwd;
        if (workDir == null || !withinRoots(workDir)) {
            return "[sandbox] 执行目录越界: " + workDir + " 不在可写根 " + writableRoots + " 之内";
        }
        String text = command == null ? "" : command.toLowerCase(Locale.ROOT);
        for (Pattern pattern : ESCAPE_PATTERNS) {
            if (pattern.matcher(text).find()) {
                return "[sandbox] 命令包含越界操作（匹配 " + pattern.pattern() + "），已拒绝";
            }
        }
        return null;
    }

    private boolean withinRoots(Path target) {
        if (target == null) {
            return false;
        }
        Path normalized = target.toAbsolutePath().normalize();
        for (Path root : writableRoots) {
            if (normalized.startsWith(root)) {
                return true;
            }
        }
        return false;
    }
}
