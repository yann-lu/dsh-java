package cn.xiaofuge.deepseek.harness.domain.spi;

/**
 * 插件生命周期状态机。
 */
public enum PluginLifecycleState {
    PENDING,
    LOADING,
    ACTIVE,
    UNLOADING,
    DISPOSED,
    FAILED
}
