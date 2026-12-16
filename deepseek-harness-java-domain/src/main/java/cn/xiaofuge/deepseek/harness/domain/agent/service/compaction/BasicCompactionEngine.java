package cn.xiaofuge.deepseek.harness.domain.agent.service.compaction;

import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ContentBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolCallBlock;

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
     * 第 oldCount 条「投影消息」对应的覆盖边界事件 seq。
     *
     * <p>投影规则在 {@link cn.xiaofuge.deepseek.harness.domain.agent.service.ConversationHistory}，
     * 这里只负责从「消息序号」换算到「事件 seq」——同一份规则不在两个地方各写一遍。</p>
     *
     * <p>上一次压缩产生的摘要消息也占一个位置（边界是那条压缩事件的 seq），
     * {@code projectedSeqs} 已经把这一步算好了。</p>
     *
     * @return 0 表示算不出来（调用方应跳过压缩）
     */
    public long coversThroughSeq(List<Long> projectedSeqs, int oldCount) {
        if (oldCount <= 0 || projectedSeqs == null || projectedSeqs.isEmpty()) {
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
