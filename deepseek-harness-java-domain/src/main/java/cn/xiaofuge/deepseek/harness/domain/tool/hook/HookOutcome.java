package cn.xiaofuge.deepseek.harness.domain.tool.hook;

/**
 * 一个 Hook 的裁决结果。
 *
 * @param decision 允许 / 拦下 / 拒绝
 * @param reason   给模型看的原因（拦下时必填，否则模型不知道该改什么）
 *
 * @author luyan
 */
public record HookOutcome(HookDecision decision, String reason) {

    private static final HookOutcome ALLOW = new HookOutcome(HookDecision.ALLOW, null);

    public static HookOutcome allow() {
        return ALLOW;
    }

    public static HookOutcome block(String reason) {
        return new HookOutcome(HookDecision.BLOCK, reason);
    }

    public static HookOutcome deny(String reason) {
        return new HookOutcome(HookDecision.DENY, reason);
    }

    /** BLOCK 与 DENY 都算拦下——执行器只需要知道「别执行」，不需要区分是哪种拦法。 */
    public boolean blocked() {
        return decision != HookDecision.ALLOW;
    }
}
