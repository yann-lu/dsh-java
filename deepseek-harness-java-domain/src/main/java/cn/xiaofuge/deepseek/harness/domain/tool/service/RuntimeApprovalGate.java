package cn.xiaofuge.deepseek.harness.domain.tool.service;

import java.util.Map;

/**
 * 运行期审批门禁：工具执行前的最后一道「问人」闸口。
 *
 * <p><b>这是本站唯一必须保留的可插拔缝</b>：执行器只认这个接口，不认识权限矩阵、
 * 不认识 Broker、也不认识 REST。默认实现 {@link #allowAll()} 让没有审批配置的
 * 场景行为与第 05 站完全一致；装配层再把 {@link MatrixRuntimeApprovalGate} 塞进来。</p>
 *
 * <p>为什么 {@code check} 是阻塞的：语义上它就是「挂起等人」。挂起期间执行器线程
 * 停在这里，前端通过 {@code requires_approval} 帧知道它在等。把「等待」做成异步回调
 * 会把 ReAct 循环切成两半，复杂度全在这一站不值得。</p>
 *
 * <p><b>与 Hook 的分工</b>：Hook 是「自动化规则」（脚本/插件判断），Gate 是「人」。
 * 两者都在执行前拦，但拒绝理由和补救路径完全不同：Hook 拦了换个做法，审批拒了要人点头。</p>
 *
 * @author luyan
 */
public interface RuntimeApprovalGate {

    /** 门禁裁决。CANCEL 在实现里也归为 DENY，但错误码不同，方便前端区分「拒绝」和「中断」。 */
    enum Decision { ALLOW, DENY }

    /** 人工裁决四分支：放行一次 / 本会话放行该工具 / 拒绝 / 取消。 */
    enum Verdict { ALLOW_ONCE, ALLOW_SESSION, DENY, CANCEL }

    /**
     * 判定一次工具调用是否允许执行。
     *
     * @param toolName  工具名
     * @param arguments 已解析的参数（门禁可以据此显示「要跑什么命令」，也可以细粒度判定）
     */
    Decision check(String toolName, Map<String, Object> arguments);

    /**
     * 预判这次调用是否会进入「挂起等人工」。
     *
     * <p>执行器在真正阻塞<b>之前</b>用它推一条 {@code requires_approval} 信号——
     * 否则前端只看到「卡住了」，分不清是工具慢还是等人。</p>
     */
    default boolean requiresApproval(String toolName) {
        return false;
    }

    /** 放行一切：没有审批需求的场景用它，行为与第 05 站一致。 */
    static RuntimeApprovalGate allowAll() {
        return (toolName, arguments) -> Decision.ALLOW;
    }

    /** 一次待审批的工具调用。 */
    record ApprovalRequest(
            String sessionId,
            String toolName,
            String displayCommand,
            Map<String, Object> arguments
    ) {
        public ApprovalRequest {
            arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        }
    }
}
