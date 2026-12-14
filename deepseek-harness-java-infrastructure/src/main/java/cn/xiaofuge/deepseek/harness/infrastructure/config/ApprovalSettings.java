package cn.xiaofuge.deepseek.harness.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * {@code harness.approval.*} 的配置绑定。
 *
 * <p>为什么用 {@code @ConfigurationProperties} 而不是 {@code @Value}：YAML 里的
 * {@code required-tools} 是列表，{@code @Value} 拿到的会是 "[a, b]" 这样一个字符串，
 * 转换器不一定能拆对；配置绑定是 Spring Boot 为结构化配置准备的正路，列表、默认值、
 * 松散命名都帮你处理。</p>
 *
 * <p>默认值刻意写成「最保守的那个集合」：配置缺失时 shell 和写文件都需要审批，
 * 而不是变成全放行。</p>
 *
 * @param requiredTools    需要人工审批的工具名
 * @param runtimeTimeoutMs 等待人工裁决的时长，超时按 DENY
 *
 * @author luyan
 */
@ConfigurationProperties(prefix = "harness.approval")
public record ApprovalSettings(List<String> requiredTools, Long runtimeTimeoutMs) {

    public ApprovalSettings {
        requiredTools = requiredTools == null || requiredTools.isEmpty()
                ? List.of("shell_execute", "fs_write")
                : List.copyOf(requiredTools);
        runtimeTimeoutMs = runtimeTimeoutMs == null || runtimeTimeoutMs <= 0
                ? 600_000L
                : runtimeTimeoutMs;
    }
}
