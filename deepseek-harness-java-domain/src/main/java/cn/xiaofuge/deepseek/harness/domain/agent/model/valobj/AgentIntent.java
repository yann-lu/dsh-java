package cn.xiaofuge.deepseek.harness.domain.agent.model.valobj;

/**
 * 一条用户消息的意图分类。
 *
 * <p><b>它只影响提示词，不决定权限。</b>这是刻意的边界：分类是正则启发式，
 * 永远会有判错的时候；如果拿它去决定「能不能写文件」，判错就是安全事故。
 * 真正的权限归审批门禁（第 06 站）和沙箱，两者互不替代。</p>
 *
 * <p>四个取值的用途：</p>
 * <ul>
 *   <li>{@link #CHAT}：寒暄。不要给模型塞工具指令，否则它会去翻目录。</li>
 *   <li>{@link #CODE_QUESTION}：问原理、求解释。允许工具，但不主动催促。</li>
 *   <li>{@link #TASK_EXECUTION}：明确要动手。注入「先查后做、用工具」的指令。</li>
 *   <li>{@link #CLARIFICATION}：信息不足，模型该反问而不是猜。</li>
 * </ul>
 *
 * @author luyan
 */
public enum AgentIntent {

    CHAT,
    CODE_QUESTION,
    TASK_EXECUTION,
    CLARIFICATION;

    /** 是否该在系统提示里注入「优先用工具」的指令。 */
    public boolean prefersTools() {
        return this == TASK_EXECUTION || this == CODE_QUESTION;
    }
}
