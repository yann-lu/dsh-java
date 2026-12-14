package cn.xiaofuge.deepseek.harness.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code harness.sandbox.*} 的配置绑定。
 *
 * <p>只绑定了本站在用的字段；{@code shell-enabled}/{@code fs-enabled} 先保留在
 * 配置文件里但不读——第 12/14 站做插件与生产化时会用它们整体开关工具。</p>
 *
 * @param defaultMode 默认沙箱模式（READ_ONLY / WORKSPACE_WRITE / DANGER_FULL_ACCESS）
 *
 * @author luyan
 */
@ConfigurationProperties(prefix = "harness.sandbox")
public record SandboxSettings(String defaultMode, Boolean shellEnabled, Boolean fsEnabled) {

    public SandboxSettings {
        defaultMode = defaultMode == null || defaultMode.isBlank() ? "WORKSPACE_WRITE" : defaultMode;
        shellEnabled = shellEnabled == null || shellEnabled;
        fsEnabled = fsEnabled == null || fsEnabled;
    }
}
