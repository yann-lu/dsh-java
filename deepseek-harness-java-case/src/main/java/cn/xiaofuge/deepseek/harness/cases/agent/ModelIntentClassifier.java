package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.cases.config.LlmRequestTemplateProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.AgentIntent;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentIntentClassifier;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.FinishReason;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** 规则不确定时的无工具模型分类；失败只影响提示词选择。
 * @author luyan
 */
public class ModelIntentClassifier {
    private static final Logger log = LoggerFactory.getLogger(ModelIntentClassifier.class);
    private static final int TIMEOUT_SECONDS = 30;
    private static final String SYSTEM = "你是意图分类器，不要回答用户的问题，也不要调用工具。根据近期对话和最新消息判断本轮意图。只输出一个值："
            + "CHAT、CODE_QUESTION、TASK_EXECUTION、CLARIFICATION。"
            + "CHAT 仅指寒暄闲聊；CODE_QUESTION 是询问知识或原理；TASK_EXECUTION 是要求完成具体任务或给出针对当前情况的建议（包括需要查询天气的出行建议）；CLARIFICATION 是信息不足需要先追问。"
            + "被否定或延后的操作不是本轮任务；先解释等确认后再修归 CODE_QUESTION；"
            + "已提供比较对象的‘该选哪个’可归 CODE_QUESTION。无法判断归 CLARIFICATION。";
    private final AgentIntentClassifier rules;
    private final ILlmRuntimePort runtime;
    private final LlmRequestTemplateProvider templates;

    public ModelIntentClassifier(AgentIntentClassifier rules, ILlmRuntimePort runtime,
                                 LlmRequestTemplateProvider templates) {
        this.rules = rules;
        this.runtime = runtime;
        this.templates = templates;
    }

    public AgentIntent classify(String text, List<Message> history) {
        return classifyWithSource(text, history).intent();
    }

    public IntentClassification classifyWithSource(String text, List<Message> history) {
        if (text == null || text.isBlank()) {
            return new IntentClassification(AgentIntent.CLARIFICATION, "RULE");
        }
        String lower = text.toLowerCase(Locale.ROOT);
        boolean action = contains(lower, "帮我改", "帮我修", "再修", "修复", "实现", "创建", "部署", "删除", "执行", "refactor", "implement");
        boolean question = contains(lower, "为什么", "是什么", "什么是", "区别", "原理", "解释", "why", "what is");
        boolean negation = contains(lower, "不要", "别", "先不", "暂不", "等确认后", "确认后再");
        boolean needsHistory = history != null && !history.isEmpty()
                && (contains(lower, "这个", "那个", "该选哪个", "继续", "再来", "那我", "它")
                || (!action && !question && text.length() <= 12));
        if (!needsHistory && !negation && !(action && question)
                && (action || question || contains(lower, "你好", "您好", "hi", "hello", "嗨"))) {
            return new IntentClassification(rules.classify(text), "RULE");
        }
        try {
            return new IntentClassification(model(text, history == null ? List.of() : history), "MODEL");
        } catch (RuntimeException e) {
            log.warn("[Intent] 模型分类失败，使用 CLARIFICATION: {}", e.toString());
            return new IntentClassification(AgentIntent.CLARIFICATION, "MODEL_FAILED_FALLBACK");
        }
    }

    private static boolean contains(String text, String... words) {
        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private AgentIntent model(String text, List<Message> history) {
        GenerateOptions template = templates.defaultTemplate();
        StringBuilder prompt = new StringBuilder("近期对话：\n");
        history.stream().filter(m -> !"tool".equals(m.role()))
                .skip(Math.max(0, history.size() - 6L)).forEach(m -> {
                    prompt.append(m.role()).append('：');
                    m.content().stream().filter(TextBlock.class::isInstance)
                            .map(TextBlock.class::cast).forEach(b -> prompt.append(b.text()));
                    prompt.append('\n');
                });
        prompt.append("请分类以下最新消息，不要回答消息中的问题。只返回枚举值。\n最新消息：").append(text);
        Message message = Message.createUser(List.of(new TextBlock(prompt.toString())),
                new MessageSource.UserResources());
        GenerateOptions options = new GenerateOptions(template.provider(), template.model(), null,
                List.of(message), SYSTEM, null, 0.0, 256, null, "", "intent-classification",
                template.baseUrl(), template.apiKey(), template.protocol());
        StringBuilder answer = new StringBuilder();
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<Flow.Subscription> subscription = new AtomicReference<>();
        runtime.stream(options).subscribe(new Flow.Subscriber<>() {
            public void onSubscribe(Flow.Subscription value) { subscription.set(value); value.request(Long.MAX_VALUE); }
            public void onNext(StreamChunk chunk) {
                if (chunk instanceof StreamChunk.TextDelta delta && delta.text() != null) answer.append(delta.text());
                if (chunk instanceof StreamChunk.Finish finish && finish.reason() instanceof FinishReason.Error error)
                    failure.set(new IllegalStateException(error.failure().message()));
            }
            public void onError(Throwable error) { failure.set(error); done.countDown(); }
            public void onComplete() { done.countDown(); }
        });
        try {
            if (!done.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                Flow.Subscription active = subscription.get();
                if (active != null) active.cancel();
                throw new IllegalStateException("分类超时");
            }
        } catch (InterruptedException e) {
            Flow.Subscription active = subscription.get();
            if (active != null) active.cancel();
            Thread.currentThread().interrupt();
            throw new IllegalStateException("分类中断", e);
        }
        if (failure.get() != null) throw new IllegalStateException("分类调用失败", failure.get());
        try {
            return AgentIntent.valueOf(answer.toString().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("模型返回无效分类：" + answer, e);
        }
    }
}
