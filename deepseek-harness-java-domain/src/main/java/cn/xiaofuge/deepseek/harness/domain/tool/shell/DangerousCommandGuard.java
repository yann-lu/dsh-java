package cn.xiaofuge.deepseek.harness.domain.tool.shell;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 危险命令守卫：文本级黑名单，审批之外的第二层防线。
 *
 * <p>分工：<b>审批</b>决定「谁放行」，本守卫决定「永远不放行」。所以即使审批通过了、
 * 沙箱是 FULL_ACCESS，{@code rm -rf /} 这种也照样拦。</p>
 *
 * <p>它是正则匹配，<b>一定可以被绕过</b>（拼接、编码、变量展开）。它的价值是挡住
 * 模型最常犯的那类错误，不是对抗恶意攻击者——恶意攻击者的答案是容器隔离，不是正则。</p>
 *
 * <p>只内置几条最致命的规则；要加规则用构造器传正则，不鼓励改这个类。</p>
 *
 * @author luyan
 */
public class DangerousCommandGuard {

    private static final List<Pattern> BUILTIN = List.of(
            // 递归强删根/家目录（rm -rf /、rm -fr ~）
            Pattern.compile("\\brm\\b[^\\n;|]*-[a-z]*[rf][a-z]*[^\\n;|]*\\s+(/|/\\*|~|\\$home)(\\s|$)"),
            Pattern.compile("\\brm\\b[^\\n;|]*--no-preserve-root\\b"),
            // 写块设备 / 格式化（注意 /dev 前不加 \b：`of=/dev/sda` 里 `=` 与 `/` 都是非单词字符）
            Pattern.compile("\\b(dd|mkfs|mkfs\\.[a-z0-9]+|fdisk|parted|wipefs|shred)\\b[^\\n;|]*/dev/(sd|nvme|vd|hd|disk|mapper/)"),
            Pattern.compile("\\bmkfs(\\.|\\s|$)"),
            // fork 炸弹
            Pattern.compile(":\\s*\\(\\s*\\)\\s*\\{[^}]*:\\s*\\|\\s*:"),
            // 关机/重启
            Pattern.compile("\\b(shutdown|poweroff|halt|reboot)\\b(\\s|$)"),
            // 直写系统关键文件
            Pattern.compile(">\\s*/(etc/(passwd|shadow|sudoers)|boot)"),
            // 远程脚本直接执行
            Pattern.compile("\\b(curl|wget)\\b[^\\n|]*\\|\\s*(sudo\\s+)?(ba|z|fi)?sh\\b")
    );

    private final List<Pattern> extra;

    public DangerousCommandGuard() {
        this(List.of());
    }

    /** @param extraRegexes 额外规则（配置里加，不用改代码）；统一大小写不敏感，避免「写了一条规则却漏了小写命令」 */
    public DangerousCommandGuard(List<String> extraRegexes) {
        this.extra = extraRegexes == null ? List.of()
                : extraRegexes.stream()
                        .map(regex -> Pattern.compile(regex, Pattern.CASE_INSENSITIVE))
                        .toList();
    }

    /**
     * @return null 表示放行；否则是拦截原因（会原样回填给模型）
     */
    public String check(String command) {
        if (command == null || command.isBlank()) {
            return null;
        }
        String normalized = command.toLowerCase(Locale.ROOT);
        for (Pattern pattern : BUILTIN) {
            if (pattern.matcher(normalized).find()) {
                return "危险命令已被拦截（匹配规则 " + pattern.pattern() + "）";
            }
        }
        for (Pattern pattern : extra) {
            if (pattern.matcher(command).find()) {
                return "危险命令已被拦截（自定义规则 " + pattern.pattern() + "）";
            }
        }
        return null;
    }
}
