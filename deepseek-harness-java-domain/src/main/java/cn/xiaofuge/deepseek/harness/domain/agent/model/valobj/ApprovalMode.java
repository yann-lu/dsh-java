package cn.xiaofuge.deepseek.harness.domain.agent.model.valobj;

/**
 * 一次会话的运行审批模式。
 *
 * <p>三档语义：</p>
 * <ul>
 *   <li>{@link #REQUEST_APPROVAL}：命中「需审批工具」就挂起等人裁决（默认）；</li>
 *   <li>{@link #AUTO_APPROVE}：命中也不问人，直接放行（等价于「我自己负责」）；</li>
 *   <li>{@link #FULL_OPEN}：审批门禁整体绕过——连「是否需审批」都不查。</li>
 * </ul>
 *
 * <p>区别在细节上：AUTO_APPROVE 仍然受权限矩阵约束（矩阵里没有的工具本来也不拦），
 * FULL_OPEN 是真绕过，留给受信任的自动化场景。生产环境要限制谁能传 FULL_OPEN。</p>
 *
 * @author luyan
 */
public enum ApprovalMode {

    REQUEST_APPROVAL,
    AUTO_APPROVE,
    FULL_OPEN;

    /** 容错解析：null/空 → 默认要审批；大小写、连字符都接受（allow-once 那种前端写法不在这里，仅模式）。 */
    public static ApprovalMode from(String value) {
        if (value == null || value.isBlank()) {
            return REQUEST_APPROVAL;
        }
        try {
            return valueOf(value.trim().toUpperCase().replace('-', '_'));
        } catch (IllegalArgumentException ignored) {
            // 不认识的模式按最安全的那档处理：宁可多问一次，也不要静默放行
            return REQUEST_APPROVAL;
        }
    }
}
