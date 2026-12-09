package cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj;

import java.util.EnumSet;
import java.util.Set;

/**
 * 可投影（surface）事件类型的判定。
 *
 * <p>为什么需要它：不是每个事件都对应"给前端看的可见内容"。
 * 轮/步边界、请求元数据、Inbox 拼接等是**运行时内部事实**；chunk 是 SSE 实时通道的素材，
 * 也不是渲染真相。投影器（SurfaceProjector）只关心真正进入对话呈现面的内容事件。</p>
 *
 * <p>取值对齐原版：USER_MESSAGE / ASSISTANT_MESSAGE / TOOL_RESULT。
 * 工具调用（TOOL_CALL）与 todo 等留给后续站按原版语义补。</p>
 */
public final class SurfaceEventType {

    private static final Set<SessionEventType> SURFACE_TYPES = EnumSet.of(
            SessionEventType.USER_MESSAGE,
            SessionEventType.ASSISTANT_MESSAGE,
            SessionEventType.TOOL_RESULT
    );

    private SurfaceEventType() {
    }

    public static boolean isSurfaceEventType(SessionEventType type) {
        return type != null && SURFACE_TYPES.contains(type);
    }
}
