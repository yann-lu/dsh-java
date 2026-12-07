package cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj;

import java.util.EnumSet;
import java.util.Set;

/**
 * 可投影（surface）事件类型的判定。
 *
 * <p>为什么需要它：不是每个事件都对应"给前端看的可见内容"。
 * 轮/步边界、请求元数据、Inbox 拼接等是**运行时内部事实**，投影器（SurfaceProjector）
 * 只关心真正进入对话呈现面的内容事件——消息、工具调用、todo 等。</p>
 *
 * <p>Stage 03 先只放内容主线 5 类；第 04/11 站补 TodoWrite 等。</p>
 */
public final class SurfaceEventType {

    private static final Set<SessionEventType> SURFACE_TYPES = EnumSet.of(
            SessionEventType.USER_MESSAGE,
            SessionEventType.ASSISTANT_CHUNK,
            SessionEventType.ASSISTANT_MESSAGE,
            SessionEventType.TOOL_CALL,
            SessionEventType.TOOL_RESULT
    );

    private SurfaceEventType() {
    }

    public static boolean isSurfaceEventType(SessionEventType type) {
        return type != null && SURFACE_TYPES.contains(type);
    }
}
