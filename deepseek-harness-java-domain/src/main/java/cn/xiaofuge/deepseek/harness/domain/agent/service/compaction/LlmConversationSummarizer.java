package cn.xiaofuge.deepseek.harness.domain.agent.service.compaction;

import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.FinishReason;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 用模型做摘要：一次纯文本请求，不带工具。
 *
 * <p>它复用主循环的 {@link ILlmRuntimePort}，但<b>不</b>复用 ReactLoopAgent——
 * 摘要不需要 ReAct、不需要事件账本、不需要工具。套用循环反而要把「这是工具回合」的
 * 分支都绕过一遍，得不偿失。</p>
 *
 * <p>失败时抛异常：压缩是优化，不是正确性的一环。调用方抓住异常跳过本轮压缩即可，
 * 历史只是大一点，会话照常继续。</p>
 *
 * @author luyan
 */
public class LlmConversationSummarizer implements ConversationSummarizer {

    private static final String SYSTEM = "你是一个对话摘要助手。只输出摘要正文，不要寒暄，不要解释你在做什么。";
    private static final String INSTRUCTION = """
            请把下面这段对话压缩成一段不超过 200 字的摘要，必须保留：
            1) 用户的目标与约束；2) 已经做出的决定；3) 涉及的文件名、命令、关键结论；
            4) 还没解决的问题。

            对话：
            """;

    private static final long TIMEOUT_SECONDS = 60;

    private final ILlmRuntimePort llmRuntimePort;
    private final GenerateOptions template;

    public LlmConversationSummarizer(ILlmRuntimePort llmRuntimePort, GenerateOptions template) {
        this.llmRuntimePort = llmRuntimePort;
        this.template = template;
    }

    @Override
    public String summarize(String transcript) {
        Message prompt = Message.createUser(
                List.of(new TextBlock(INSTRUCTION + transcript)),
                new MessageSource.UserResources());
        GenerateOptions options = new GenerateOptions(
                template.provider(),
                template.model(),
                template.reasoningEffort(),
                List.of(prompt),
                SYSTEM,
                null,
                0.3,
                2000,
                null,
                template.sessionId(),
                "compaction",
                template.baseUrl(),
                template.apiKey(),
                template.protocol());

        StringBuilder summary = new StringBuilder();
        CountDownLatch done = new CountDownLatch(1);
        Throwable[] error = new Throwable[1];
        FinishReason[] finish = new FinishReason[1];

        llmRuntimePort.stream(options).subscribe(new java.util.concurrent.Flow.Subscriber<>() {
            @Override
            public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(StreamChunk item) {
                if (item instanceof StreamChunk.TextDelta delta && delta.text() != null) {
                    summary.append(delta.text());
                } else if (item instanceof StreamChunk.Finish f) {
                    finish[0] = f.reason();
                }
            }

            @Override
            public void onError(Throwable throwable) {
                error[0] = throwable;
                done.countDown();
            }

            @Override
            public void onComplete() {
                done.countDown();
            }
        });

        try {
            if (!done.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("摘要请求超时（" + TIMEOUT_SECONDS + "s）");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("摘要请求被中断", e);
        }
        if (error[0] != null) {
            throw new IllegalStateException("摘要请求失败：" + error[0].getMessage(), error[0]);
        }
        if (finish[0] instanceof FinishReason.Error failure) {
            throw new IllegalStateException("摘要请求失败：" + failure.failure().message());
        }
        String text = summary.toString().trim();
        if (text.isEmpty()) {
            throw new IllegalStateException("摘要为空");
        }
        return text;
    }
}
