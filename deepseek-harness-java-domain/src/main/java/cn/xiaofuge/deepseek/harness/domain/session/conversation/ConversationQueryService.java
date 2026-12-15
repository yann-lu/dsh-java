package cn.xiaofuge.deepseek.harness.domain.session.conversation;

import cn.xiaofuge.deepseek.harness.domain.agent.service.compaction.CompactionPayload;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ContentBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolCallBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.ISessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionHeader;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 控制台查询：把「已落账的事件」翻译成会话列表、消息列表、事件列表。
 *
 * <p>它是只读的，只依赖 {@link ISessionEventStore}——换成 JDBC 之后这里一行不用改，
 * 这也是第 03 站坚持「领域只面向端口」的回报。</p>
 *
 * <p>消息列表展示的是<b>整段历史</b>（包括被压缩掉的部分），压缩事件单独渲染成一条
 * {@code summary}。原因：控制台的职责是审计「发生过什么」，而模型看到的是投影后
 * 的视图——两者不该混为一谈，否则你永远无法核对摘要是否篡改了事实。</p>
 *
 * @author luyan
 */
public class ConversationQueryService {

    private static final int DEFAULT_LIMIT = 50;

    private final ISessionEventStore eventStore;

    public ConversationQueryService(ISessionEventStore eventStore) {
        this.eventStore = eventStore;
    }

    public List<SessionSummary> listSessions(int limit) {
        int actualLimit = limit > 0 ? limit : DEFAULT_LIMIT;
        List<SessionSummary> sessions = new ArrayList<>();
        for (SessionHeader header : eventStore.listSessionHeaders(actualLimit)) {
            List<SessionEvent> events = eventStore.readAll(header.sessionId());
            sessions.add(new SessionSummary(
                    header.sessionId(),
                    header.agentId(),
                    header.cwd(),
                    header.createdAt().toString(),
                    events.size(),
                    events.isEmpty() ? 0 : events.get(events.size() - 1).seq(),
                    messageCount(events)));
        }
        return sessions;
    }

    /** 整段会话的消息视图（审计用，包含被压缩的原文）。 */
    public List<Map<String, Object>> messages(String sessionId) {
        List<Map<String, Object>> messages = new ArrayList<>();
        String pendingCallName = null;
        for (SessionEvent event : eventStore.readAll(sessionId)) {
            if (event instanceof SessionEvent.UserMessage e) {
                Map<String, Object> item = base("user", e.data().turn(), textOf(e.data().message()));
                messages.add(item);
            } else if (event instanceof SessionEvent.AssistantMessage e) {
                Map<String, Object> item = base("assistant", e.data().turn(), textOf(e.data().message()));
                List<Map<String, Object>> calls = toolCallsOf(e.data().message());
                if (!calls.isEmpty()) {
                    item.put("toolCalls", calls);
                }
                messages.add(item);
            } else if (event instanceof SessionEvent.ToolCall e) {
                pendingCallName = e.data().name();
            } else if (event instanceof SessionEvent.ToolResult e) {
                Map<String, Object> item = base("tool", e.data().turn(), e.data().content());
                item.put("toolCallId", e.data().callId());
                item.put("toolName", pendingCallName != null ? pendingCallName : e.data().name());
                item.put("isError", e.data().error());
                item.put("durationMs", e.data().durationMs());
                messages.add(item);
            } else if (event instanceof SessionEvent.Generic g && g.type() == SessionEventType.SESSION_COMPACT) {
                CompactionPayload payload = CompactionPayload.decode(g.payload());
                if (payload != null) {
                    Map<String, Object> item = base("summary", 0, payload.summary());
                    item.put("coversThroughSeq", payload.coversThroughSeq());
                    messages.add(item);
                }
            }
        }
        return messages;
    }

    /** 原始事件视图（分页：afterSeq 之后）。 */
    public List<EventView> events(String sessionId, long afterSeq) {
        List<EventView> views = new ArrayList<>();
        List<SessionEvent> events = afterSeq > 0
                ? eventStore.readAfter(sessionId, afterSeq)
                : eventStore.readAll(sessionId);
        for (SessionEvent event : events) {
            views.add(new EventView(
                    event.seq(),
                    event.type().wireName(),
                    event.time().toString(),
                    event.isSurfaceEvent(),
                    payloadPreview(event)));
        }
        return views;
    }

    private static int messageCount(List<SessionEvent> events) {
        int count = 0;
        for (SessionEvent event : events) {
            if (event instanceof SessionEvent.UserMessage
                    || event instanceof SessionEvent.AssistantMessage
                    || event instanceof SessionEvent.ToolResult) {
                count++;
            }
        }
        return count;
    }

    private static Map<String, Object> base(String role, long turn, String content) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("role", role);
        item.put("turn", turn);
        item.put("content", content == null ? "" : content);
        return item;
    }

    private static String textOf(Message message) {
        StringBuilder text = new StringBuilder();
        for (ContentBlock block : message.content()) {
            if (block instanceof cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock t) {
                text.append(t.text());
            }
        }
        return text.toString();
    }

    private static List<Map<String, Object>> toolCallsOf(Message message) {
        List<Map<String, Object>> calls = new ArrayList<>();
        for (ContentBlock block : message.content()) {
            if (block instanceof ToolCallBlock call) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("callId", call.id());
                item.put("toolName", call.name());
                item.put("arguments", call.arguments());
                calls.add(item);
            }
        }
        return calls;
    }

    private static String payloadPreview(SessionEvent event) {
        String json;
        try {
            json = cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventCodec.encode(event);
        } catch (RuntimeException e) {
            return event.getClass().getSimpleName();
        }
        return json.length() > 2000 ? json.substring(0, 2000) + "…" : json;
    }

    /** 会话列表行。 */
    public record SessionSummary(
            String sessionId,
            String agentId,
            String cwd,
            String createdAt,
            int eventCount,
            long lastSeq,
            int messageCount
    ) {
    }

    /** 事件列表行。 */
    public record EventView(
            long seq,
            String type,
            String time,
            boolean surface,
            String payload
    ) {
    }
}
