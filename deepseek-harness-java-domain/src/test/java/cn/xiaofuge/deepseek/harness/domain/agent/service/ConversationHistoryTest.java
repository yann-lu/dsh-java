package cn.xiaofuge.deepseek.harness.domain.agent.service;

import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolCallBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TurnEndReason;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ConversationHistory} 单元测试：事件账本 → 模型可用的对话历史。
 *
 * <p>要锁住两件在多轮对话里会直接炸掉的事：</p>
 * <ul>
 *   <li><b>带 tool_call 的 assistant 消息必须保留</b>。它是 tool 消息的配对对象，
 *       丢了它，模型收到一条「来历不明」的工具结果，供应商多半直接 400。</li>
 *   <li><b>残缺的最后一轮要被截掉</b>。进程被杀时账本尾部会留下没有结果的 tool_call，
 *       原样发出去同样被拒。</li>
 * </ul>
 */
class ConversationHistoryTest {

    private final ConversationHistory history = new ConversationHistory();

    @Test
    void rebuild_mapsUserAssistantAndTool_skippingChunksAndBoundaries() {
        SessionLog log = new SessionLog("s-1");
        Message user = userMessage("读一下文件");
        log.append(SessionEventFactory.userMessage(1, 1, user));
        log.append(SessionEventFactory.turnStart());
        log.append(SessionEventFactory.stepStart(1, 1));

        // 模型要工具
        Message assistantWithCall = assistantMessage(
                new TextBlock("我来看看"),
                new ToolCallBlock("call_1", "fs_read", "{\"path\":\"a.txt\"}"));
        log.append(SessionEventFactory.assistantMessage(1, 1, assistantWithCall, null));
        log.append(SessionEventFactory.toolCall(1, 1, "call_1", "fs_read", "{\"path\":\"a.txt\"}"));

        // 流式增量不该进历史（它的内容已经在 assistantMessage 里）
        log.append(SessionEventFactory.assistantChunk(1, 1, "我来看看", "text-delta"));

        log.append(SessionEventFactory.toolResult(1, 1, "call_1", "fs_read", false, "文件内容", 5));
        log.append(SessionEventFactory.stepEnd(1, 1));
        log.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));

        List<Message> conversation = history.rebuild(log);

        assertEquals(3, conversation.size(), "user + assistant(带tool_call) + tool，chunk 与边界都不算");
        assertEquals(List.of("user", "assistant", "tool"),
                conversation.stream().map(Message::role).toList());

        // 带 tool_call 的 assistant 消息必须保住——它是 tool 消息的配对对象
        Message assistant = conversation.get(1);
        assertTrue(assistant.content().stream().anyMatch(b -> b instanceof ToolCallBlock),
                "丢了 ToolCallBlock，下一轮 tool 消息就无处配对");

        Message tool = conversation.get(2);
        assertEquals("tool", tool.role());
    }

    @Test
    void rebuildCompletedTurns_dropsTrailingIncompleteTurn() {
        SessionLog log = new SessionLog("s-2");
        // 第一轮：完整
        log.append(SessionEventFactory.userMessage(1, 1, userMessage("第一句")));
        log.append(SessionEventFactory.turnStart());
        log.append(SessionEventFactory.assistantMessage(1, 1,
                assistantMessage(new TextBlock("第一答")), null));
        log.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));

        // 第二轮：崩在半路——只有 tool_call，没有 tool 结果
        log.append(SessionEventFactory.userMessage(2, 1, userMessage("第二句")));
        log.append(SessionEventFactory.turnStart());
        log.append(SessionEventFactory.assistantMessage(2, 1,
                assistantMessage(new ToolCallBlock("call_x", "fs_read", "{}")), null));
        log.append(SessionEventFactory.toolCall(2, 1, "call_x", "fs_read", "{}"));

        List<Message> completed = history.rebuildCompletedTurns(log);

        assertEquals(2, completed.size(), "只保留第一个完整轮次：user + assistant");
        assertEquals("第一答", textOf(completed.get(1)));

        // 对照：rebuild 会把残缺的第二轮也带出来（这是它存在的意义——完整回放）
        assertEquals(4, history.rebuild(log).size());
    }

    @Test
    void rebuildCompletedTurns_emptyWhenNothingFinished() {
        SessionLog log = new SessionLog("s-3");
        log.append(SessionEventFactory.userMessage(1, 1, userMessage("刚说了一句就挂了")));

        assertTrue(history.rebuildCompletedTurns(log).isEmpty());
    }

    private static Message userMessage(String text) {
        return Message.createUser(List.of(new TextBlock(text)), new MessageSource.UserResources());
    }

    private static Message assistantMessage(cn.xiaofuge.deepseek.harness.domain.model.valobj.ContentBlock... blocks) {
        return Message.createAssistant(List.of(blocks),
                new MessageSource.ModelMessageSource("deepseek", "mock"));
    }

    private static String textOf(Message message) {
        StringBuilder text = new StringBuilder();
        for (var block : message.content()) {
            if (block instanceof TextBlock textBlock) {
                text.append(textBlock.text());
            }
        }
        return text.toString();
    }
}
