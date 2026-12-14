package cn.xiaofuge.deepseek.harness.domain.tool.service;

import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolCallPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolResultPayload;

/**
 * 工具执行的生命周期回调：调用开始、等待审批、执行结束。
 *
 * <p>SSE 层实现它推 {@code step_break} / {@code tool_result} 帧；
 * 不需要实时推送时传 {@link #NOOP}。</p>
 *
 * <p>第 06 站新增 {@link #onApprovalRequired}：它在<b>阻塞等待之前</b>触发。
 * 没有它，前端只能看到「工具卡片挂住了」，分不清是命令跑得慢还是等人在点按钮。</p>
 *
 * @author luyan
 */
public interface ToolLifecycleListener {

    void onCall(ToolCallPayload payload);

    /**
     * 这次调用即将进入人工审批（随后会阻塞）。
     *
     * <p>默认实现什么都不做——非流式调用方不需要这个信号，兼容旧实现。</p>
     */
    default void onApprovalRequired(ToolCallPayload payload) {
    }

    void onResult(ToolResultPayload payload);

    /** 什么也不做的实现：一次性调用、单测等场景用。 */
    ToolLifecycleListener NOOP = new ToolLifecycleListener() {
        @Override public void onCall(ToolCallPayload payload) { }
        @Override public void onResult(ToolResultPayload payload) { }
    };
}
