package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.cases.config.LlmRequestTemplateProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.AgentIntent;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentIntentClassifier;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.LlmAdapter;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.*;

/** 主链路意图分类的冲突、上下文和失败语义。
 * @author luyan
 */
class ModelIntentClassifierTest {
    @Test
    void should_report_rule_source() {
        assertEquals(new IntentClassification(AgentIntent.CODE_QUESTION, "RULE"),
                classifier("unused").classifyWithSource("什么是 JVM", List.of()));
    }

    @Test
    void should_report_model_source() {
        assertEquals(new IntentClassification(AgentIntent.CODE_QUESTION, "MODEL"),
                classifier("CODE_QUESTION").classifyWithSource("不要帮我修复，只解释原因", List.of()));
    }

    @Test
    void should_report_failed_model_fallback_source() {
        assertEquals(new IntentClassification(AgentIntent.CLARIFICATION, "MODEL_FAILED_FALLBACK"),
                classifier("不是合法分类").classifyWithSource("为什么报错帮我修一下", List.of()));
    }

    @Test
    void should_use_model_for_conflict_without_tools() {
        ModelIntentClassifier classifier = classifier("CODE_QUESTION");
        assertEquals(AgentIntent.CODE_QUESTION,
                classifier.classify("不要帮我修复，只解释原因", List.of()));
    }

    @Test
    void should_use_history_for_followup() {
        Message previous = Message.createUser(List.of(new TextBlock("Redis 和 MySQL 该选哪个")),
                new MessageSource.UserResources());
        assertEquals(AgentIntent.CODE_QUESTION,
                classifier("CODE_QUESTION").classify("那我该选哪个？", List.of(previous)));
    }

    @Test
    void should_fall_back_when_model_returns_invalid_value() {
        assertEquals(AgentIntent.CLARIFICATION,
                classifier("不是合法分类").classify("为什么报错帮我修一下", List.of()));
    }

    @Test
    void should_use_model_when_negated_action_is_missing_from_fast_path_words() {
        assertEquals(AgentIntent.CODE_QUESTION,
                classifier("CODE_QUESTION").classify("解释什么是端口占用，不要运行命令", List.of()));
    }

    @Test
    void should_send_travel_question_as_classification_request() {
        assertEquals(AgentIntent.TASK_EXECUTION, classifier("TASK_EXECUTION").classify(
                "我在苏州，想明天去杭州玩，开车去，应该穿什么衣服啊？", List.of()));
    }

    private static ModelIntentClassifier classifier(String answer) {
        ILlmRuntimePort runtime = new ILlmRuntimePort() {
            public void registerAdapter(String provider, LlmAdapter adapter) { }
            public void unregisterAdapter(String provider) { }
            public List<LlmAdapter.LlmProviderInfo> listProviders() { return List.of(); }
            public List<LlmAdapter.LlmModelInfo> listModels(String provider) { return List.of(); }
            public LlmAdapter.LlmResolvedModelInfo resolveModel(String provider, String model) { return null; }
            @Override
            public Flow.Publisher<StreamChunk> stream(GenerateOptions options) {
                assertNull(options.tools());
                assertEquals("intent-classification", options.purpose());
                assertNull(options.reasoningEffort());
                assertEquals(256, options.maxTokens());
                assertTrue(options.system().contains("不要回答用户的问题"));
                assertTrue(options.messages().get(0).content().toString().contains("只返回枚举值"));
                return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {
                    public void request(long n) {
                        subscriber.onNext(new StreamChunk.TextDelta(0, answer));
                        subscriber.onComplete();
                    }
                    public void cancel() { }
                });
            }
        };
        return new ModelIntentClassifier(new AgentIntentClassifier(), runtime,
                LlmRequestTemplateProvider.forTest("http://localhost:1/v1", "", "test"));
    }
}
