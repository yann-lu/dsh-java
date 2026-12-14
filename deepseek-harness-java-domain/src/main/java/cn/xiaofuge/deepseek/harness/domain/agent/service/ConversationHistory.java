package cn.xiaofuge.deepseek.harness.domain.agent.service;

import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;

import java.util.ArrayList;
import java.util.List;

/**
 * 从事件账本重建「要发给模型的对话历史」。
 *
 * <p>这是第 05 站真正有含量的地方。第 04 站每次请求都从一条 user 消息起步，
 * 所以「重建历史」这个问题不存在；一旦 Agent 跨轮复用同一个 SessionLog，
 * 第二轮就必须把第一轮的问答重新喂给模型，否则模型完全不知道刚才聊了什么。</p>
 *
 * <p><b>为什么不直接缓存 List&lt;Message&gt;</b>：那样内存里就同时存在「事件流」和
 * 「消息列表」两份真相，一旦两者不一致（漏记一条事件、或缓存被改），你无法判断谁对。
 * 事件是既成事实，消息列表是它的投影——需要时投影一次，成本极低（千级事件遍历），
 * 换来的是「永远只有一份真相」。</p>
 *
 * <p><b>取哪几类事件</b>：</p>
 * <ul>
 *   <li>{@code UserMessage}：用户说的</li>
 *   <li>{@code AssistantMessage}：模型说的（<b>带 ToolCallBlock</b> 的那种也要，见下）</li>
 *   <li>{@code ToolResult}：工具回的，要还原成 {@code role=tool} 消息</li>
 *   <li>其余全跳过：chunk 是增量原料（拼起来就是 AssistantMessage，重复了）、
 *       ToolCall 是事件（内容已在 AssistantMessage 的 ToolCallBlock 里）、
 *       轮/步边界和 Generic 不是对话内容</li>
 * </ul>
 *
 * <p><b>最容易漏的一点</b>：带 tool_call 的那条 assistant 消息必须保留。
 * 下一轮的 tool 消息靠 {@code tool_call_id} 与它配对，只留 tool 不留 assistant，
 * 模型会看到一个「来历不明」的工具结果，多数供应商直接 400。</p>
 *
 * @author luyan
 */
public class ConversationHistory {

    /**
     * 重建整段对话。
     *
     * @param session 事件账本
     * @return 按事件顺序排列的对话；可直接作为 ReactLoopAgent 的初始 conversation
     */
    public List<Message> rebuild(SessionLog session) {
        List<Message> conversation = new ArrayList<>();
        for (SessionEvent event : session.events()) {
            if (event instanceof SessionEvent.UserMessage e) {
                conversation.add(e.data().message());
            } else if (event instanceof SessionEvent.AssistantMessage e) {
                conversation.add(e.data().message());
            } else if (event instanceof SessionEvent.ToolResult e) {
                conversation.add(toToolMessage(e));
            }
        }
        return conversation;
    }

    /**
     * 重建历史，但**只到最后一个 turnEnd 为止**。
     *
     * <p>用途：上一轮如果中途崩了（进程被杀、模型超时），账本尾部会留下半截事件——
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
        List<Message> conversation = new ArrayList<>();
        for (int i = 0; i <= lastTurnEnd; i++) {
            SessionEvent event = events.get(i);
            if (event instanceof SessionEvent.UserMessage e) {
                conversation.add(e.data().message());
            } else if (event instanceof SessionEvent.AssistantMessage e) {
                conversation.add(e.data().message());
            } else if (event instanceof SessionEvent.ToolResult e) {
                conversation.add(toToolMessage(e));
            }
        }
        return conversation;
    }

    /**
     * 事件里的工具结果 → {@code role=tool} 消息。
     *
     * <p>为什么要把 content 包成 {@code TextBlock}：事件里存的是扁平字符串（方便落库和回放），
     * 而模型请求要的是内容块列表。这一层转换放在这里，是因为它属于「投影」的职责——
     * 存储形态服务于查询，请求形态服务于模型，两者不该互相迁就。</p>
     */
    private static Message toToolMessage(SessionEvent.ToolResult event) {
        var payload = event.data();
        return Message.createToolResult(
                payload.callId(),
                List.of(new TextBlock(payload.content() == null ? "" : payload.content())),
                payload.error());
    }
}
