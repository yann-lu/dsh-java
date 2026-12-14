package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.cases.orchestration.AbstractStrategyRouter;
import cn.xiaofuge.deepseek.harness.cases.orchestration.AgentMessageContext;
import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentRun;
import cn.xiaofuge.deepseek.harness.domain.agent.service.run.ReactLoopAgent;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ContentBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolCallBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolResultBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.ISessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolCallPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolResultPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 节点四（终点）：把本轮跑出来的事件投影成响应 DTO。
 *
 * <p>它是唯一产出结果的节点，所以它的返回值非 null，链到此为止。</p>
 *
 * <p><b>只投影本轮，不投影全部历史</b>——这是最容易写错的一处。SSE 的 {@code done} 帧
 * 携带 messages 是给前端「和增量渲染对账」用的；如果塞进整段历史，前端会把前几轮的
 * 气泡再画一遍。所以这里按 turn 号过滤，只取最后一轮。</p>
 *
 * <p><b>turn 号怎么来</b>：取账本里出现过的最大 turn 值。不依赖 Dispatch 传参，
 * 是因为「本轮是哪一轮」这个概念本来就写在事件里了；再传一遍等于有两份真相。</p>
 *
 * <p><b>为什么要按 callId 合并</b>：ToolCall 与 ToolResult 是两条独立事件（一个记「请求了什么」，
 * 一个记「回了什么、花了多久」）。DTO 里它们是同一张卡片的两面，所以按 callId 把
 * tool 名字和耗时挂到对应结果上，前端不用自己再拼一次。</p>
 *
 * <p><b>落库</b>：顺手把本轮新增的事件批量写进 {@link ISessionEventStore}。
 * 放在 Collect 而不是 Dispatch，是因为「一轮完整了」这个时点只有这里知道。</p>
 *
 * @author luyan
 */
public class AgentCollectNode extends AbstractStrategyRouter<AgentMessageRequestDTO, AgentMessageContext,
        AgentMessageResponseDTO> {

    private static final Logger log = LoggerFactory.getLogger(AgentCollectNode.class);

    private final ISessionEventStore sessionEventStore;

    public AgentCollectNode(ISessionEventStore sessionEventStore) {
        // 终点节点：没有下一个
        super(null);
        this.sessionEventStore = sessionEventStore;
    }

    @Override
    protected AgentMessageResponseDTO doApply(AgentMessageRequestDTO request, AgentMessageContext context) {
        AgentRun agent = context.agent();
        ReactLoopAgent.TurnResult turnResult = context.turnResult();
        if (agent == null || turnResult == null) {
            throw new IllegalStateException("Collect 拿不到本轮结果，Dispatch 未执行或中途失败？");
        }

        SessionLog session = agent.sessionLog();

        // 本轮 = 账本里最大的 turn 号
        long currentTurn = maxTurn(session);
        List<Map<String, Object>> messages = projectTurn(session, currentTurn);

        // 只落增量：会话复用后账本一直在变长，整本重写会在库里留下重复 seq
        List<SessionEvent> incremental = session.events().stream()
                .filter(event -> event.seq() > agent.persistedSeq())
                .toList();
        if (!incremental.isEmpty()) {
            sessionEventStore.appendBatch(session.sessionId(), incremental);
            agent.persistedSeq(incremental.get(incremental.size() - 1).seq());
        }

        log.info("[Collect] agentId={} turn={} 本轮消息 {} 条，新增事件 {} 条，账本累计 {} 条",
                agent.agentId(), currentTurn, messages.size(), incremental.size(), session.size());

        return new AgentMessageResponseDTO(
                request.agentId(),
                session.sessionId(),
                agent.phase() == AgentRun.Phase.RUNNING ? "running" : "idle",
                messages,
                null,
                turnResult.error());
    }

    /**
     * 把某一轮的事件投影成协议消息。
     *
     * <p>三类事件进入序列：UserMessage / AssistantMessage / ToolResult。
     * 其余（StepStart、StepEnd、AssistantChunk、ToolCall、TurnStart、TurnEnd）都是
     * 「过程事实」而不是「对话内容」。ToolCall 尤其容易被误加——它的信息已经在
     * AssistantMessage 的 ToolCallBlock 里了，加一遍就成了重复消息。</p>
     */
    private static List<Map<String, Object>> projectTurn(SessionLog session, long turn) {
        // 先收集本轮的 ToolCall，用来给 ToolResult 补 tool 名（两份 payload 都有名字，
        // 但配对关系才是权威来源；将来 ToolResult 不再冗余存名字时这里不用改）
        Map<String, ToolCallPayload> callsById = new LinkedHashMap<>();
        for (SessionEvent event : session.events()) {
            if (event instanceof SessionEvent.ToolCall call && call.data().turn() == turn) {
                callsById.put(call.data().callId(), call.data());
            }
        }

        List<Map<String, Object>> messages = new ArrayList<>();
        for (SessionEvent event : session.events()) {
            if (event instanceof SessionEvent.UserMessage e && e.data().turn() == turn) {
                messages.add(toMap(e.data().message()));
            } else if (event instanceof SessionEvent.AssistantMessage e && e.data().turn() == turn) {
                Map<String, Object> map = toMap(e.data().message());
                attachToolCalls(map, e.data().message());
                messages.add(map);
            } else if (event instanceof SessionEvent.ToolResult e && e.data().turn() == turn) {
                messages.add(toToolMap(e.data(), callsById.get(e.data().callId())));
            }
        }
        return messages;
    }

    /** 领域消息 → 协议 Map（role + 纯文本）。 */
    private static Map<String, Object> toMap(Message message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("role", message.role());
        map.put("content", textOf(message.content()));
        return map;
    }

    /**
     * 助手消息若带工具调用，额外挂一个 {@code toolCalls} 字段。
     *
     * <p>为什么需要它：前端要能把「模型说要调 fs_read」和后面的结果卡片对应上。
     * 只给文本的话，这条 assistant 消息的 content 可能是空字符串，界面上会是一条空消息。</p>
     */
    private static void attachToolCalls(Map<String, Object> map, Message message) {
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
        if (!calls.isEmpty()) {
            map.put("toolCalls", calls);
        }
    }

    /** 工具结果 → 协议 Map；tool 名优先取配对的 ToolCall（结果 payload 里也有，但以请求侧为准）。 */
    private static Map<String, Object> toToolMap(ToolResultPayload result,
                                                 ToolCallPayload pairedCall) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("role", "tool");
        map.put("content", result.content() == null ? "" : result.content());
        map.put("toolCallId", result.callId());
        map.put("toolName", pairedCall != null ? pairedCall.name() : result.name());
        map.put("isError", result.error());
        map.put("durationMs", result.durationMs());
        return map;
    }

    private static String textOf(List<ContentBlock> content) {
        StringBuilder text = new StringBuilder();
        for (ContentBlock block : content) {
            if (block instanceof TextBlock textBlock) {
                text.append(textBlock.text());
            } else if (block instanceof ToolResultBlock toolResult) {
                text.append(textOf(toolResult.content()));
            }
        }
        return text.toString();
    }

    private static long maxTurn(SessionLog session) {
        long max = 0;
        for (SessionEvent event : session.events()) {
            long turn = turnOf(event);
            if (turn > max) {
                max = turn;
            }
        }
        return max;
    }

    /** 取事件所属的轮次；不含轮次信息的事件（TurnStart/TurnEnd/Generic）返回 0。 */
    private static long turnOf(SessionEvent event) {
        if (event instanceof SessionEvent.UserMessage e) {
            return e.data().turn();
        }
        if (event instanceof SessionEvent.AssistantMessage e) {
            return e.data().turn();
        }
        if (event instanceof SessionEvent.ToolResult e) {
            return e.data().turn();
        }
        if (event instanceof SessionEvent.ToolCall e) {
            return e.data().turn();
        }
        if (event instanceof SessionEvent.StepStart e) {
            return e.turn();
        }
        if (event instanceof SessionEvent.StepEnd e) {
            return e.turn();
        }
        return 0;
    }
}
