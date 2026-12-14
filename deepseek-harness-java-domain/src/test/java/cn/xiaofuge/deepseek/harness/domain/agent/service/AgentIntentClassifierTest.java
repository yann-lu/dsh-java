package cn.xiaofuge.deepseek.harness.domain.agent.service;

import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.AgentIntent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link AgentIntentClassifier} 单元测试。
 *
 * <p>重点不在「每条都判对」——正则永远判不全。要锁住的是两件更容易错的事：</p>
 * <ul>
 *   <li><b>整句寒暄才算 CHAT</b>：一旦写成「包含寒暄词」，{@code 你好，帮我改代码}
 *       就会退化成闲聊，工具指令不注入，模型开始不动手。</li>
 *   <li><b>动作优先于疑问</b>：{@code 为什么这段代码报错，帮我修一下} 是要动手的，
 *       不是要讲解。顺序反了它会只讲不做。</li>
 * </ul>
 */
class AgentIntentClassifierTest {

    private final AgentIntentClassifier classifier = new AgentIntentClassifier();

    @Test
    void greetingOnly_isChat() {
        assertEquals(AgentIntent.CHAT, classifier.classify("你好"));
        assertEquals(AgentIntent.CHAT, classifier.classify("  Hello!  "));
        assertEquals(AgentIntent.CHAT, classifier.classify("在吗？"));
    }

    @Test
    void greetingPlusTask_isNotChat() {
        // 这是最关键的一条：包含寒暄词但其实是任务
        assertEquals(AgentIntent.TASK_EXECUTION, classifier.classify("你好，帮我改一下这个类"));
        assertEquals(AgentIntent.TASK_EXECUTION, classifier.classify("在吗，把日志清一下"));
    }

    @Test
    void actionBeatsQuestion_whenBothSignalsPresent() {
        assertEquals(AgentIntent.TASK_EXECUTION,
                classifier.classify("为什么这段代码报错，帮我修一下"));
    }

    @Test
    void questionWithoutAction_isCodeQuestion() {
        assertEquals(AgentIntent.CODE_QUESTION, classifier.classify("ReAct 循环的原理是什么"));
        assertEquals(AgentIntent.CODE_QUESTION, classifier.classify("讲讲事件溯源和 CRUD 的区别"));
    }

    @Test
    void blankMessage_isClarification() {
        assertEquals(AgentIntent.CLARIFICATION, classifier.classify(null));
        assertEquals(AgentIntent.CLARIFICATION, classifier.classify("   "));
    }

    @Test
    void prefersTools_onlyForWorkIntents() {
        assertTrue(AgentIntent.TASK_EXECUTION.prefersTools());
        assertTrue(AgentIntent.CODE_QUESTION.prefersTools());
        assertFalse(AgentIntent.CHAT.prefersTools(), "闲聊不该被催着调工具");
        assertFalse(AgentIntent.CLARIFICATION.prefersTools());
    }
}
