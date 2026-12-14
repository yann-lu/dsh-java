package cn.xiaofuge.deepseek.harness.domain.session.event.service;

import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceOp;

import java.util.ArrayList;
import java.util.List;

/**
 * 事件 → 前端操作的投影器（简化版，刻意不用设计模式）。
 *
 * <p>只投影进入呈现面的事件（{@link SessionEvent#isSurfaceEvent()}），
 * 输出 {@link SurfaceOp.Append} / {@link SurfaceOp.Replace}：</p>
 *
 * <pre>
 * UserMessage      → Append（画一个用户气泡）
 * AssistantMessage → Append（画一条完整助手消息）
 * 其它事件          → 跳过（chunk 走 SSE 实时通道；轮/步边界、Generic 不是给人看的内容）
 * </pre>
 *
 * <p>为什么 chunk 不进投影：投影的是"回放时的渲染真相"，增量只是 SSE 的实时素材；
 * 混在一起会把 reasoning 追加进助手气泡。原版同样把 ASSISTANT_CHUNK 排除在 surface 之外。</p>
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
        if (!event.isSurfaceEvent()) {
            return null;
        }
        if (event instanceof SessionEvent.UserMessage) {
            return new SurfaceOp.Append();
        }
        if (event instanceof SessionEvent.AssistantMessage) {
            // chunk 不走投影，此处只需追加完整消息；Replace 留给后续工具卡片场景
            return new SurfaceOp.Append();
        }
        if (event instanceof SessionEvent.ToolResult) {
            // 工具结果卡片：第 04 站起进入呈现面
            return new SurfaceOp.Append();
        }
        return null;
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
