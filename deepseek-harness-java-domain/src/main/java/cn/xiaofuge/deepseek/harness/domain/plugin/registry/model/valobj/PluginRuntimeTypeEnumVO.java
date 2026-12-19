package cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.valobj;

/**
 * 插件运行时类型。
 */
public enum PluginRuntimeTypeEnumVO {
    JAVA_NATIVE,
    DSH_NODE_BRIDGE,
    CODEX,
    CORDIS;

    public static PluginRuntimeTypeEnumVO fromCode(String code) {
        if (code == null || code.isBlank()) {
            return JAVA_NATIVE;
        }
        try {
            return valueOf(code.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown plugin runtimeType: " + code);
        }
    }
}
