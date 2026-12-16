package cn.xiaofuge.deepseek.harness.domain.task.execution.adapter.port;

import java.util.List;

/**
 * 任务执行端口：真正把 prompt 跑一遍的地方。
 *
 * <p>领域层只定义「给定 sessionId + prompt + 允许的工具，跑完告诉我成没成」；
 * 实现放在用例层复用第 04–07 站的 Agent 链路（ReAct / 工具 / 审批 / 落库）。
 * 把它抽成端口的理由和第 04 站的 {@code ILlmRuntimePort} 一样：
 * 单测可以塞假实现验证状态机，不用真的调模型。</p>
 *
 * @author luyan
 */
public interface ITaskExecutionPort {

    TaskExecutionOutcome execute(String sessionId, String prompt, List<String> enabledTools);

    /**
     * 执行结果。失败不一定是异常（模型返回 error、工具全失败…），
     * 统一收成结果对象，让状态机决定落 COMPLETED 还是 FAILED。
     */
    record TaskExecutionOutcome(boolean success, String content, String error) {

        public static TaskExecutionOutcome ok(String content) {
            return new TaskExecutionOutcome(true, content, null);
        }

        public static TaskExecutionOutcome fail(String error) {
            return new TaskExecutionOutcome(false, null, error);
        }
    }
}
