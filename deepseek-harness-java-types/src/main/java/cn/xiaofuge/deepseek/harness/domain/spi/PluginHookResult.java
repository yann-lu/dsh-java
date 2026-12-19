package cn.xiaofuge.deepseek.harness.domain.spi;

import java.util.Optional;

/**
 * 插件 Hook 回调结果；decision 为 BLOCK/DENY 会阻止动作，null 表示不表达意见。
 */
public record PluginHookResult(
        Optional<String> decision,
        Optional<String> reason,
        Optional<String> additionalContext,
        Optional<String> systemMessage
) {
    public PluginHookResult {
        decision = decision == null ? Optional.empty() : decision;
        reason = reason == null ? Optional.empty() : reason;
        additionalContext = additionalContext == null ? Optional.empty() : additionalContext;
        systemMessage = systemMessage == null ? Optional.empty() : systemMessage;
    }

    public static PluginHookResult allow() {
        return new PluginHookResult(Optional.of("ALLOW"), Optional.empty(), Optional.empty(), Optional.empty());
    }

    public static PluginHookResult block(String reason) {
        return new PluginHookResult(Optional.of("BLOCK"), Optional.ofNullable(reason), Optional.empty(), Optional.empty());
    }

    public static PluginHookResult deny(String reason) {
        return new PluginHookResult(Optional.of("DENY"), Optional.ofNullable(reason), Optional.empty(), Optional.empty());
    }

    public static PluginHookResult context(String additionalContext) {
        return new PluginHookResult(Optional.empty(), Optional.empty(), Optional.ofNullable(additionalContext), Optional.empty());
    }
}
