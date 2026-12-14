package cn.xiaofuge.deepseek.harness.domain.tool.service;

import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolCallPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolResultPayload;

/**
 * 工具执行的两个时间点：开始跑（call）和跑完（result）。
 *
 * <p>SSE 层实现它推 {@code step_break} / {@code tool_result} 帧；
 * 不需要实时推送时传 {@link #NOOP}。</p>
 *
 * @author luyan
 */
public interface ToolLifecycleListener {

    void onCall(ToolCallPayload payload);

    void onResult(ToolResultPayload payload);

    /** 什么也不做的实现：一次性调用、单测等场景用。 */
    ToolLifecycleListener NOOP = new ToolLifecycleListener() {
        @Override public void onCall(ToolCallPayload payload) { }
        @Override public void onResult(ToolResultPayload payload) { }
    };
}
