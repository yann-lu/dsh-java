package cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.valobj;

/**
 * 插件安装状态机。
 */
public enum PluginInstallStatusEnumVO {
    REGISTERED,
    ACTIVE,
    DISABLED,
    FAILED,
    UNINSTALLED
}
