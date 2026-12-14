package cn.xiaofuge.deepseek.harness.domain.tool.hook;

/**
 * Hook 的裁决。三个值够用了：允许、拦下、拒绝。
 *
 * <p>{@code BLOCK} 与 {@code DENY} 在执行器眼里效果相同（都不执行工具），分开是为了
 * 语义：BLOCK 是「这个动作不该做」，DENY 是「这个主体不该做」。审计日志里看这两个词
 * 能直接分出是规则问题还是权限问题。</p>
 *
 * @author luyan
 */
public enum HookDecision {
    ALLOW,
    BLOCK,
    DENY
}
