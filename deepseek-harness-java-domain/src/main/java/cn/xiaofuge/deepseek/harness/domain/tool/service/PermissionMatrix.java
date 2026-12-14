package cn.xiaofuge.deepseek.harness.domain.tool.service;

import java.util.Collection;
import java.util.Set;

/**
 * 权限矩阵：哪些工具名需要人工审批。
 *
 * <p>它只是一个不可变集合，刻意不做成「服务 + 端口 + VO」三件套：
 * 读配置的动作在装配层（{@code harness.approval.required-tools}），
 * 领域里只需要一个能回答「这个名字要不要问人」的东西。</p>
 *
 * <p>默认拒绝的名单为空 = 什么都不拦；名单里有 {@code shell_execute} 才拦 shell。
 * 注意它是<b>按工具名</b>匹配，不看参数——参数级细粒度判定属于 Hook 的活。</p>
 *
 * @author luyan
 */
public record PermissionMatrix(Set<String> approvalRequiredTools) {

    public PermissionMatrix {
        approvalRequiredTools = approvalRequiredTools == null ? Set.of() : Set.copyOf(approvalRequiredTools);
    }

    public static PermissionMatrix of(Collection<String> toolNames) {
        return new PermissionMatrix(toolNames == null ? Set.of() : Set.copyOf(toolNames));
    }

    public static PermissionMatrix empty() {
        return new PermissionMatrix(Set.of());
    }

    public boolean requires(String toolName) {
        return toolName != null && approvalRequiredTools.contains(toolName);
    }
}
