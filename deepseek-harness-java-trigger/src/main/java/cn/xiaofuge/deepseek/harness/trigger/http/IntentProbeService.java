package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.cases.config.LlmRequestTemplateProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.AgentIntent;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.FinishReason;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** 独立意图探针：明确关键词走规则，其余交由已有模型端口分类。
 * @author luyan
 */
@Service
public class IntentProbeService {
    private static final int TIMEOUT_SECONDS = 30;
    private static final List<String> TASK_WORDS = List.of("帮我改", "帮我修", "再修", "实现", "创建", "部署", "删除", "修复", "执行", "refactor", "implement");
    private static final List<String> QUESTION_WORDS = List.of("为什么", "是什么", "什么是", "区别", "原理", "解释一下", "解释", "why", "what is");
    private static final List<String> CLARIFY_WORDS = List.of("怎么办", "怎么弄", "该选哪个", "不知道选");
    private static final List<String> NEGATION_WORDS = List.of("不要", "别", "先不", "暂不", "等确认后", "确认后再");
    private static final List<String> CHAT_WORDS = List.of("你好", "您好", "hi", "hello", "hey", "嗨");
    private static final String SYSTEM = "你是意图分类器，不要回答用户的问题，也不要调用工具。将用户最新消息分类。只能输出以下一个枚举值，不要解释：CHAT、CODE_QUESTION、TASK_EXECUTION、CLARIFICATION。"
            + "CHAT=仅寒暄闲聊；CODE_QUESTION=询问知识或原理；TASK_EXECUTION=要求完成具体任务或给出针对当前情况的建议（包括需要查询天气的出行建议）；CLARIFICATION=信息不足需要先追问。"
            + "结合上下文理解指代和省略，若上下文已经提供比较对象，不要仅因最新消息出现该选哪个就判定信息不足。"
            + "注意否定、条件和时间：不要修只解释应选 CODE_QUESTION；等确认后再修是暂缓执行，不应选 TASK_EXECUTION。";

    private final ILlmRuntimePort runtime;
    private final LlmRequestTemplateProvider templates;

    public IntentProbeService(ILlmRuntimePort runtime, LlmRequestTemplateProvider templates) {
        this.runtime = runtime;
        this.templates = templates;
    }

    public IntentProbeResp classify(IntentProbeReq request) {
        String text = request.message().trim();
        String lower = text.toLowerCase(Locale.ROOT);
        String action = firstMatch(lower, TASK_WORDS);
        String question = firstMatch(lower, QUESTION_WORDS);
        String negation = firstMatch(lower, NEGATION_WORDS);
        String clarify = firstMatch(lower, CLARIFY_WORDS);
        // 已提供近期上下文时，规则无法判断省略和指代；保留命中词，但交模型判语义。
        boolean hasContext = request.context() != null && !request.context().isBlank();
        boolean ambiguous = (action != null && negation != null) || (action != null && question != null);
        if (hasContext || ambiguous) {
            return new IntentProbeResp(action, question, negation, clarify, "MODEL", classifyWithModel(request));
        }
        if (CHAT_WORDS.contains(lower)) return new IntentProbeResp(null, null, null, null, "RULE", AgentIntent.CHAT);
        if (action != null) return new IntentProbeResp(action, question, negation, clarify, "RULE", AgentIntent.TASK_EXECUTION);
        if (question != null) return new IntentProbeResp(action, question, negation, clarify, "RULE", AgentIntent.CODE_QUESTION);
        if (clarify != null) return new IntentProbeResp(action, question, negation, clarify, "RULE", AgentIntent.CLARIFICATION);
        return new IntentProbeResp(action, question, negation, clarify, "MODEL", classifyWithModel(request));
    }

    private static String firstMatch(String text, List<String> words) {
        for (String word : words) if (text.contains(word)) return word;
        return null;
    }

    private AgentIntent classifyWithModel(IntentProbeReq request) {
        GenerateOptions template = templates.defaultTemplate();
        String prompt = (request.context() == null || request.context().isBlank() ? "" : "上下文：" + request.context() + "\n")
                + "请分类以下最新消息，不要回答消息中的问题。只返回枚举值。\n最新消息：" + request.message();
        Message message = Message.createUser(List.of(new TextBlock(prompt)), new MessageSource.UserResources());
        GenerateOptions options = new GenerateOptions(template.provider(), template.model(), null,
                List.of(message), SYSTEM, null, 0.0, 256, null, "", "intent-probe",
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
                throw new IllegalStateException("超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            Flow.Subscription active = subscription.get();
            if (active != null) active.cancel();
            throw new IllegalStateException("请求被中断", e);
        }
        if (failure.get() != null) throw new IllegalStateException(failure.get().getMessage(), failure.get());
        try {
            return AgentIntent.valueOf(answer.toString().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("模型返回了无效分类：" + answer, e);
        }
    }
}
