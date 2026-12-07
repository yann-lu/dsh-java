package cn.xiaofuge.deepseek.harness.domain.session.event.service;

import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceOp;

import java.util.ArrayList;
import java.util.List;

/**
 * 事件 → 前端操作的投影器（简化版，刻意不用设计模式）。
 *
 * <p>干什么：把"发生过什么"翻译成"界面该怎么变"。
 * 输入是一串事件，输出是 {@link SurfaceOp.Append} / {@link SurfaceOp.Replace}：</p>
 *
 * <pre>
 * UserMessage      → Append（画一个用户气泡）
 * AssistantChunk   → Append（往当前助手气泡追加文字，这就是打字机效果）
 * AssistantMessage → Replace（用完整消息替换掉增量累积的那段，纠正最终状态）
 * 其它事件          → 跳过（轮/步边界、Generic 等不是给人看的内容）
 * </pre>
 *
 * <p>为什么单独成类、不塞进 SessionLog：SessionLog 只负责"记事实"，投影负责"解释事实"。
 * 同一条事件流将来可以有多个投影（前端渲染、审计、统计），互不影响。</p>
 *
 * <p>简化说明：原版投影器带独立的 SurfaceOp 类型体系与多消费者，这里一个方法直给，
 * 目的是看懂"事件流如何驱动界面"，不追求扩展性。</p>
 */
public class SurfaceProjector {

    /**
     * 投影一条事件。返回 null 表示这条事件不产生界面变化。
     */
    public SurfaceOp project(SessionEvent event) {
        if (event instanceof SessionEvent.UserMessage) {
            return new SurfaceOp.Append();
        }
        if (event instanceof SessionEvent.AssistantChunk) {
            // 增量：追加到当前助手气泡（前端表现为逐字出现）
            return new SurfaceOp.Append();
        }
        if (event instanceof SessionEvent.AssistantMessage) {
            // 完整消息：替换掉前面增量累积的内容，保证终态精确
            return new SurfaceOp.Replace(0, Long.MAX_VALUE);
        }
        return null; // TurnStart / TurnEnd / StepStart / StepEnd / Generic：不是给人看的
    }

    /**
     * 批量投影，跳过无界面变化的事件。
     */
    public List<SurfaceOp> projectAll(List<SessionEvent> events) {
        List<SurfaceOp> ops = new ArrayList<>();
        for (SessionEvent event : events) {
            SurfaceOp op = project(event);
            if (op != null) {
                ops.add(op);
            }
        }
        return ops;
    }
}
