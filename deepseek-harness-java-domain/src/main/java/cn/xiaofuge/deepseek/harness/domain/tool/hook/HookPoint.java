package cn.xiaofuge.deepseek.harness.domain.tool.hook;

/**
 * Hook 的触发点。
 *
 * <p>只留工作流里真正有人用的四个，外加两个占位：</p>
 * <ul>
 *   <li>{@code PRE_TOOL_USE} / {@code POST_TOOL_USE}：执行前后，PRE 可以拦，POST 只能看；</li>
 *   <li>{@code USER_PROMPT_SUBMIT}：用户消息进入前（将来做敏感词/审计）；</li>
 *   <li>{@code SESSION_START}：会话建立时；</li>
 *   <li>{@code STOP} / {@code NOTIFICATION}：任务结束与通知，留给第 08 站用到时再接。</li>
 * </ul>
 *
 * <p>原版还有 HookDialect（CLAUDE_CODE / DSH）两套协议方言，本站不要——
 * 我们只做「Java 里注册一个函数」这一种，方言是给外部脚本用的兼容层，等真有脚本 Hook 再加。</p>
 *
 * @author luyan
 */
public enum HookPoint {
    PRE_TOOL_USE,
    POST_TOOL_USE,
    USER_PROMPT_SUBMIT,
    SESSION_START,
    STOP,
    NOTIFICATION
}
