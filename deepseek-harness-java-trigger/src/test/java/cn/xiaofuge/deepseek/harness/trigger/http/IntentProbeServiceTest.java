package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.cases.config.LlmRequestTemplateProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.AgentIntent;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm.InMemoryLlmRuntimePort;
import org.junit.jupiter.api.Test;

import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.*;

/** 独立意图探针的规则与模型失败验证。
 * @author luyan
 */
class IntentProbeServiceTest {
    @Test
    void should_classify_travel_question_with_model_only() {
        InMemoryLlmRuntimePort runtime = new InMemoryLlmRuntimePort() {
            @Override
            public Flow.Publisher<StreamChunk> stream(cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions options) {
                assertNull(options.reasoningEffort());
                assertEquals(256, options.maxTokens());
                assertTrue(options.system().contains("不要回答用户的问题"));
                assertTrue(options.messages().get(0).content().toString().contains("只返回枚举值"));
                return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {
                    public void request(long n) {
                        subscriber.onNext(new StreamChunk.TextDelta(0, "TASK_EXECUTION"));
                        subscriber.onComplete();
                    }
                    public void cancel() { }
                });
            }
        };
        IntentProbeService service = new IntentProbeService(runtime,
                LlmRequestTemplateProvider.forTest("http://localhost:1/v1", "", "test"));
        IntentProbeResp result = service.classify(new IntentProbeReq(
                "我在苏州，想明天去杭州玩，开车去，应该穿什么衣服啊？", null));
        assertEquals("MODEL", result.route());
        assertEquals(AgentIntent.TASK_EXECUTION, result.classification());
    }

    @Test
    void should_return_keyword_without_model_when_rule_matches() {
        IntentProbeService service = new IntentProbeService(null, null);
        IntentProbeResp result = service.classify(new IntentProbeReq("帮我修这个问题", null));
        assertEquals("帮我修", result.matchedActionKeyword());
        assertNull(result.matchedQuestionKeyword());
        assertNull(result.matchedNegationKeyword());
        assertEquals("RULE", result.route());
        assertEquals(AgentIntent.TASK_EXECUTION, result.classification());
    }

    @Test
    void should_use_context_for_clarification_keyword() {
        InMemoryLlmRuntimePort runtime = new InMemoryLlmRuntimePort() {
            @Override
            public Flow.Publisher<StreamChunk> stream(cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions options) {
                String prompt = options.messages().get(0).content().toString();
                assertTrue(prompt.contains("Redis 和 MySQL 的区别"));
                assertTrue(prompt.contains("那我该选哪个？"));
                return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {
                    public void request(long n) {
                        subscriber.onNext(new StreamChunk.TextDelta(0, "CODE_QUESTION"));
                        subscriber.onComplete();
                    }
                    public void cancel() {}
                });
            }
        };
        IntentProbeService service = new IntentProbeService(runtime,
                LlmRequestTemplateProvider.forTest("http://localhost:1/v1", "", "test"));
        IntentProbeResp withoutContext = service.classify(new IntentProbeReq("那我该选哪个？", null));
        assertEquals("RULE", withoutContext.route());
        assertEquals("该选哪个", withoutContext.matchedClarificationKeyword());
        assertEquals(AgentIntent.CLARIFICATION, withoutContext.classification());
        IntentProbeResp withContext = service.classify(new IntentProbeReq("那我该选哪个？", "已讨论 Redis 和 MySQL 的区别"));
        assertEquals("MODEL", withContext.route());
        assertEquals("该选哪个", withContext.matchedClarificationKeyword());
        assertEquals(AgentIntent.CODE_QUESTION, withContext.classification());
    }

    @Test
    void should_use_model_for_conflicting_signals_with_context() {
        InMemoryLlmRuntimePort runtime = new InMemoryLlmRuntimePort() {
            @Override
            public Flow.Publisher<StreamChunk> stream(cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions options) {
                assertTrue(options.messages().get(0).content().toString().contains("上一轮日志"));
                return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {
                    public void request(long n) {
                        subscriber.onNext(new StreamChunk.TextDelta(0, "CODE_QUESTION"));
                        subscriber.onComplete();
                    }
                    public void cancel() {}
                });
            }
        };
        IntentProbeService service = new IntentProbeService(runtime,
                LlmRequestTemplateProvider.forTest("http://localhost:1/v1", "", "test"));
        IntentProbeResp negated = service.classify(new IntentProbeReq("不要帮我修复只解释原因", "上一轮日志"));
        assertEquals("MODEL", negated.route());
        assertEquals("帮我修", negated.matchedActionKeyword());
        assertEquals("不要", negated.matchedNegationKeyword());
        assertEquals("解释", negated.matchedQuestionKeyword());
        assertEquals(AgentIntent.CODE_QUESTION, negated.classification());
        IntentProbeResp conflict = service.classify(new IntentProbeReq("为什么报错帮我修一下", "上一轮日志"));
        assertEquals("为什么", conflict.matchedQuestionKeyword());
        assertEquals("MODEL", conflict.route());
        IntentProbeResp deferred = service.classify(new IntentProbeReq("等确认后再修", "上一轮日志"));
        assertEquals("等确认后", deferred.matchedNegationKeyword());
        assertEquals("MODEL", deferred.route());
    }

    @Test
    void should_report_model_failure_when_rule_is_uncertain() {
        InMemoryLlmRuntimePort runtime = new InMemoryLlmRuntimePort() {
            @Override
            public Flow.Publisher<StreamChunk> stream(cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions options) {
                assertTrue(options.messages().get(0).content().toString().contains("历史上下文"));
                return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {
                    public void request(long n) { subscriber.onError(new IllegalStateException("unavailable")); }
                    public void cancel() {}
                });
            }
        };
        IntentProbeService service = new IntentProbeService(runtime,
                LlmRequestTemplateProvider.forTest("http://localhost:1/v1", "", "test"));
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> service.classify(new IntentProbeReq("这个呢", "历史上下文")));
        assertTrue(error.getMessage().contains("unavailable"));
    }
}
