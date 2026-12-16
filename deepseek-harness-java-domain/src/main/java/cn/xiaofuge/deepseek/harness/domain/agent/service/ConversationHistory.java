package cn.xiaofuge.deepseek.harness.domain.agent.service;

import cn.xiaofuge.deepseek.harness.domain.agent.service.compaction.CompactionPayload;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType;

import java.util.ArrayList;
import java.util.List;

/**
 * 从事件账本重建「要发给模型的对话历史」。
 *
 * <p>这是第 05 站真正有含量的地方：Agent 一旦跨轮复用同一个 SessionLog，
 * 第二轮就必须把第一轮的问答重新喂给模型，否则模型完全不知道刚才聊了什么。</p>
 *
 * <p><b>为什么不直接缓存 List&lt;Message&gt;</b>：那样内存里就同时存在「事件流」和
 * 「消息列表」两份真相，一旦两者不一致，你无法判断谁对。事件是既成事实，消息列表是投影。</p>
 *
 * <p><b>取哪几类事件</b>：UserMessage / AssistantMessage / ToolResult。
 * 其余全跳过：chunk 是增量原料（内容已在 AssistantMessage 里）、ToolCall 的内容已在
 * AssistantMessage 的 ToolCallBlock 里、轮/步边界和 Generic 不是对话内容。</p>
 *
 * <p><b>第 07 站新增：压缩摘要</b>。遇到 {@code SESSION_COMPACT} 事件时，以它为界——
 * seq 不大于 {@code coversThroughSeq} 的事件全部跳过，用一条摘要消息替代。
 * 摘要在投影里排在第一位（它代表更早的全部内容），而不是事件实际所在的物理位置。</p>
 *
 * <p><b>最容易漏的一点</b>：带 tool_call 的那条 assistant 消息必须保留。
 * 下一轮的 tool 消息靠 {@code tool_call_id} 与它配对，只留 tool 不留 assistant，
 * 模型会看到一个「来历不明」的工具结果，多数供应商直接 400。</p>
 *
 * @author luyan
 */
public class ConversationHistory {

    /** 重建整段对话。 */
    public List<Message> rebuild(SessionLog session) {
        return project(session.events());
    }

    /**
     * 重建历史，但**只到最后一个 turnEnd 为止**。
     *
     * <p>上一轮如果中途崩了（进程被杀、模型超时），账本尾部会留下半截事件——
     * 一条没有对应 tool 结果的 assistant(tool_call)。这种残缺历史发出去会被供应商拒绝。
     * 截到最后一个完整的 turnEnd，历史就是自洽的。</p>
     */
    public List<Message> rebuildCompletedTurns(SessionLog session) {
        List<SessionEvent> events = session.events();
        int lastTurnEnd = -1;
        for (int i = 0; i < events.size(); i++) {
            if (events.get(i) instanceof SessionEvent.TurnEnd) {
                lastTurnEnd = i;
            }
        }
        if (lastTurnEnd < 0) {
            return List.of();
        }
        List<SessionEvent> slice = new ArrayList<>(events.subList(0, lastTurnEnd + 1));
        // 压缩事件可能落在最后一个 turnEnd 之后（刚写完压缩、这一轮还没结束）。
        // 投影时摘要总是排在历史最前，所以把它补进来是安全的，也避免「压了但没生效」。
        for (int i = lastTurnEnd + 1; i < events.size(); i++) {
            if (isCompaction(events.get(i))) {
                slice.add(events.get(i));
            }
        }
        return project(slice);
    }

    private static boolean isCompaction(SessionEvent event) {
        return event instanceof SessionEvent.Generic g && g.type() == SessionEventType.SESSION_COMPACT;
    }

    /** 一条压缩摘要对应的投影消息；id 用边界 seq 生成，保证同一边界重建结果稳定。 */
    public static Message summaryMessage(String summary, long coversThroughSeq) {
        return new Message(
                "compaction-" + coversThroughSeq,
                "user",
                List.of(new TextBlock("【此前对话摘要】" + summary)),
                new MessageSource.PluginSource("compaction"));
    }

    /**
     * 投影出的每条消息对应的「事件 seq」。
     *
     * <p>给压缩引擎算 {@code coversThroughSeq} 用：消息列表是事件流的投影，
     * 两者一一对应但不共享编号。这个方法和 {@link #project} 共用同一段遍历
     * （{@link #projectEntries}），投影规则只有一处，不会漂移。</p>
     */
    public List<Long> projectedSeqs(SessionLog session) {
        return projectEntries(session.events()).stream().map(Projected::seq).toList();
    }

    /** 一次投影的最小单元：来源事件 seq + 投影出的消息。 */
    private record Projected(long seq, Message message) {
    }

    private List<Message> project(List<SessionEvent> events) {
        return projectEntries(events).stream().map(Projected::message).toList();
    }

    private List<Projected> projectEntries(List<SessionEvent> events) {
        SessionEvent.Generic latestCompact = null;
        for (SessionEvent event : events) {
            if (event instanceof SessionEvent.Generic g && g.type() == SessionEventType.SESSION_COMPACT) {
                latestCompact = g;
            }
        }
        long coveredThrough = 0;
        List<Projected> entries = new ArrayList<>();
        if (latestCompact != null) {
            CompactionPayload payload = CompactionPayload.decode(latestCompact.payload());
            if (payload != null && payload.summary() != null && !payload.summary().isBlank()) {
                coveredThrough = payload.coversThroughSeq();
                entries.add(new Projected(latestCompact.seq(),
                        summaryMessage(payload.summary(), coveredThrough)));
            }
        }

        for (SessionEvent event : events) {
            if (event.seq() <= coveredThrough) {
                continue;
            }
            if (event instanceof SessionEvent.UserMessage e) {
                entries.add(new Projected(event.seq(), e.data().message()));
            } else if (event instanceof SessionEvent.AssistantMessage e) {
                entries.add(new Projected(event.seq(), e.data().message()));
            } else if (event instanceof SessionEvent.ToolResult e) {
                entries.add(new Projected(event.seq(), toToolMessage(e)));
            }
        }
        return entries;
    }

    /**
     * 事件里的工具结果 → {@code role=tool} 消息。
     *
     * <p>事件里存的是扁平字符串（方便落库和回放），而模型请求要的是内容块列表。
     * 这层转换属于「投影」的职责——存储形态服务于查询，请求形态服务于模型。</p>
     */
    private static Message toToolMessage(SessionEvent.ToolResult event) {
        var payload = event.data();
        return Message.createToolResult(
                payload.callId(),
                List.of(new TextBlock(payload.content() == null ? "" : payload.content())),
                payload.error());
    }
}
