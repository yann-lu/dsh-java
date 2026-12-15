package cn.xiaofuge.deepseek.harness.domain.agent.service.compaction;

import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ContentBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolCallBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType;

import java.util.ArrayList;
import java.util.List;

/**
 * 最简压缩引擎：判断「该不该压」，算出「压哪一段」，不负责调模型。
 *
 * <p>三件事各归各位：</p>
 * <ul>
 *   <li>本类：阈值、保留比例、被压事件的 seq 边界；</li>
 *   <li>{@link ConversationSummarizer}：把文本变成摘要（可能要调 LLM）；</li>
 *   <li>调用方（Dispatch 节点）：写压缩事件、失败时跳过。</li>
 * </ul>
 *
 * <p><b>token 估算为什么用字符数</b>：精确 token 要按模型分词器算，为一次阈值判断引一个
 * tokenizer 依赖不值得。中文约 1 字 1 token，英文约 4 字符 1 token，这里取 {@code chars/3}
 * 的折中值，宁可早压一点，也不要等超了上下文才动手。</p>
 *
 * <p><b>保留最近 1/4，最少 1 条</b>：全都压掉，模型就不知道用户最后在问什么；
 * 一条都不留（total/4 = 0）时至少留最后一条。被压的原文不会消失——事件还在库里，
 * 只是不再进入发给模型的历史。</p>
 *
 * @author luyan
 */
public class BasicCompactionEngine {

    /** 估算常数：按字符数折算 token。 */
    private static final int CHARS_PER_TOKEN = 3;

    private final int pressureThresholdTokens;
    private final int minMessagesToCompact;

    public BasicCompactionEngine(int pressureThresholdTokens, int minMessagesToCompact) {
        this.pressureThresholdTokens = Math.max(1, pressureThresholdTokens);
        this.minMessagesToCompact = Math.max(2, minMessagesToCompact);
    }

    public boolean shouldCompact(List<Message> history) {
        return history != null
                && history.size() >= minMessagesToCompact
                && estimateTokens(history) >= pressureThresholdTokens;
    }

    /** 粗糙但够用的 token 估算：所有文本字符数 / 3，外加每条消息一点固定开销。 */
    public static int estimateTokens(List<Message> history) {
        int chars = 0;
        for (Message message : history) {
            for (ContentBlock block : message.content()) {
                chars += lengthOf(block);
            }
            chars += 8; // 角色、分隔符等固定开销
        }
        return chars / CHARS_PER_TOKEN;
    }

    /** 保留最近 1/4（至少 1 条）。 */
    public int keepCount(int total) {
        return Math.max(1, total / 4);
    }

    /** 要被压缩的那一段（历史的前 3/4）。 */
    public List<Message> oldMessages(List<Message> history) {
        int keep = keepCount(history.size());
        return List.copyOf(history.subList(0, history.size() - keep));
    }

    /** 把一段消息渲染成给摘要器的纯文本。 */
    public String transcript(List<Message> messages) {
        StringBuilder text = new StringBuilder();
        for (Message message : messages) {
            text.append(message.role()).append(": ");
            for (ContentBlock block : message.content()) {
                if (block instanceof TextBlock t) {
                    text.append(t.text());
                } else if (block instanceof ToolCallBlock call) {
                    text.append("[调用 ").append(call.name()).append(' ').append(call.arguments()).append(']');
                } else if (block instanceof cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolResultBlock r) {
                    text.append("[工具结果 ");
                    for (ContentBlock inner : r.content()) {
                        if (inner instanceof TextBlock it) {
                            text.append(it.text());
                        }
                    }
                    text.append(']');
                }
            }
            text.append('\n');
        }
        return text.toString();
    }

    /**
     * 第 oldCount 条「投影消息」对应的事件 seq，作为摘要的覆盖边界。
     *
     * <p>为什么要回到事件流里算：消息列表是事件流的投影，两者一一对应但不共享 seq。
     * 摘要事件必须记住「我替代到哪一条事件为止」，否则恢复时无法判断该跳过哪些。
     * 上一次压缩产生的摘要消息也占一个位置（它的边界是那条压缩事件的 seq）。</p>
     *
     * @return 0 表示算不出来（调用方应跳过压缩）
     */
    public long coversThroughSeq(SessionLog session, int oldCount) {
        if (oldCount <= 0) {
            return 0;
        }
        List<SessionEvent> events = session.events();

        // 找到最近一次压缩：它本身在投影里是一条摘要消息
        SessionEvent.Generic latestCompact = null;
        for (SessionEvent event : events) {
            if (event instanceof SessionEvent.Generic g && g.type() == SessionEventType.SESSION_COMPACT) {
                latestCompact = g;
            }
        }
        long covered = 0;
        if (latestCompact != null) {
            CompactionPayload payload = CompactionPayload.decode(latestCompact.payload());
            covered = payload == null ? 0 : payload.coversThroughSeq();
        }

        List<Long> projectedSeqs = new ArrayList<>();
        if (latestCompact != null) {
            projectedSeqs.add(latestCompact.seq());
        }
        for (SessionEvent event : events) {
            if (event.seq() <= covered) {
                continue;
            }
            if (event instanceof SessionEvent.UserMessage
                    || event instanceof SessionEvent.AssistantMessage
                    || event instanceof SessionEvent.ToolResult) {
                projectedSeqs.add(event.seq());
            }
        }
        if (projectedSeqs.isEmpty()) {
            return 0;
        }
        return projectedSeqs.get(Math.min(oldCount, projectedSeqs.size()) - 1);
    }

    private static int lengthOf(ContentBlock block) {
        if (block instanceof TextBlock t) {
            return t.text() == null ? 0 : t.text().length();
        }
        if (block instanceof ToolCallBlock call) {
            return (call.name() == null ? 0 : call.name().length())
                    + (call.arguments() == null ? 0 : call.arguments().length());
        }
        if (block instanceof cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolResultBlock r) {
            int length = 0;
            for (ContentBlock inner : r.content()) {
                length += inner instanceof TextBlock t && t.text() != null ? t.text().length() : 0;
            }
            return length;
        }
        return 0;
    }
}
