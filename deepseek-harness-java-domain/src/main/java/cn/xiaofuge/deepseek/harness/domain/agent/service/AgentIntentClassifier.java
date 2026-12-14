package cn.xiaofuge.deepseek.harness.domain.agent.service;

import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.AgentIntent;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 意图分类：一条正则启发式，把用户消息粗分成四种。
 *
 * <p><b>为什么用正则而不是再调一次模型：</b>分类结果只用来挑提示词，用一次额外的大模型调用
 * 为它付费和增加延迟是不划算的。而且「分类错了会怎样」的代价很低——最多是少一句工具提示，
 * 模型仍然会自己判断。反过来说，如果拿分类结果去决定权限，那这点准确率就是灾难，
 * 所以权限永远不在这里（见 {@link AgentIntent} 的注释）。</p>
 *
 * <p>判定顺序很重要，不能随便换：<b>先看寒暄，再看追问，最后才看动作</b>。
 * 比如「你好，帮我改一下代码」——它其实是任务，但「你好」不该把它判成 CHAT，
 * 所以寒暄的规则必须要求<b>整句</b>只有寒暄词，而不是包含寒暄词。</p>
 *
 * @author luyan
 */
public class AgentIntentClassifier {

    /** 整句只有寒暄词才算 CHAT；允许带标点。 */
    private static final Pattern GREETING = Pattern.compile(
            "^[\\s\\p{Punct}]*(" +
                    "你好|您好|hi|hello|hey|在吗|在不在|早上好|下午好|晚上好|早|哈喽|嗨" +
                    ")[\\s\\p{Punct}!！。~～]*$",
            Pattern.CASE_INSENSITIVE);

    /** 信息不足、要模型反问的典型说法。 */
    private static final List<String> CLARIFY_HINTS = List.of(
            "怎么办", "怎么弄", "如何是好", "你觉得呢", "该选哪个", "不知道选");

    /** 明确要动手的信号。命中即任务。 */
    private static final List<String> ACTION_HINTS = List.of(
            "帮我改", "帮我修", "帮我看", "帮我写", "帮我查",
            "改一下", "改改", "改掉", "修一下", "修复", "实现", "新建", "创建", "生成", "写一个",
            "跑一下", "执行", "运行", "部署", "安装", "删除", "删掉", "重命名", "重构", "提交",
            "读取", "读一下", "看一下", "看下", "总结这", "分析这", "找一下", "搜索", "查一下",
            "清一下", "清掉", "整理", "加上", "去掉", "补上",
            "fix", "refactor", "implement", "run ", "execute");

    /** 问原理、求解释的信号。 */
    private static final List<String> QUESTION_HINTS = List.of(
            "为什么", "是什么", "什么是", "区别", "原理", "怎么理解", "如何理解",
            "讲讲", "解释一下", "能不能解释", "是怎么回事", "什么意思", "why", "what is");

    /**
     * 分类一条消息。
     *
     * @param message 用户原始文本
     * @return 永不返回 null；空/空白消息归 CLARIFICATION（没什么可做的）
     */
    public AgentIntent classify(String message) {
        if (message == null || message.isBlank()) {
            return AgentIntent.CLARIFICATION;
        }
        String text = message.trim();
        String lower = text.toLowerCase();

        // 1. 整句寒暄 → CHAT。注意必须整句匹配，否则“你好，帮我改”会被误判
        if (GREETING.matcher(text).matches()) {
            return AgentIntent.CHAT;
        }
        // 2. 动作信号优先于疑问：任务里也常带“为什么”，但它要的是动手
        if (containsAny(lower, ACTION_HINTS)) {
            return AgentIntent.TASK_EXECUTION;
        }
        // 3. 疑问信号
        if (containsAny(lower, QUESTION_HINTS)) {
            return AgentIntent.CODE_QUESTION;
        }
        // 4. 明显在等建议
        if (containsAny(lower, CLARIFY_HINTS)) {
            return AgentIntent.CLARIFICATION;
        }
        // 5. 兜底：短句当闲聊，长句当任务描述
        return text.length() <= 12 ? AgentIntent.CHAT : AgentIntent.TASK_EXECUTION;
    }

    private static boolean containsAny(String text, List<String> hints) {
        for (String hint : hints) {
            if (text.contains(hint)) {
                return true;
            }
        }
        return false;
    }
}
