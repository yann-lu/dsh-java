package cn.xiaofuge.deepseek.harness.domain.agent.service.run;

import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.FinishReason;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.llm.service.BlockAssembler;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ContentBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolCallBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolResultBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TurnEndReason;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventFactory;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.ToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolCallExecutor;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolLifecycleListener;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * ReAct 循环：Reason（模型想） → Act（调工具） → Observe（看结果） → 再 Reason。
 *
 * <p>与普通聊天用例唯一的区别就是那个 {@code while}：每步请求模型，
 * 模型如果吐了 tool_call，就执行并把结果塞回上下文，然后带着变长的消息列表再请求一次；
 * 直到模型不再要工具（或碰到步数上限）。</p>
 *
 * <p>三个必须记住的坑：</p>
 * <ul>
 *   <li><b>结果必须回填上下文</b>：只执行不回填，模型下一轮什么都不知道，会重复调同一个工具。</li>
 *   <li><b>轮次不结束</b>：工具执行完不能 turnEnd，必须继续下一 step；否则会话就“答完了”。</li>
 *   <li><b>步数上限是安全阀</b>：模型可能陷入循环，没人拦住就是无限花钱。</li>
 * </ul>
 *
 * <p>简化说明：原版是长驻的 Agent 实例 + Inbox 投递 + kick 异步驱动 + 取消令牌；
 * 这里一个方法同步跑完一个 turn，调用方（SSE 工作线程）自己就是异步的，不需要再套一层。</p>
 *
 * @author luyan
 */
public class ReactLoopAgent {

    /** 模型一步调多少轮；超出就当没工具可用，强行收口。 */
    private static final int MAX_STEPS = 50;

    private final ILlmRuntimePort llmRuntimePort;

    public ReactLoopAgent(ILlmRuntimePort llmRuntimePort) {
        this.llmRuntimePort = llmRuntimePort;
    }

    /**
     * 一轮对话的结果。
     *
     * @param messages        本轮完整的消息轨迹（user → assistant(+tool_calls) → tool → assistant …）
     * @param finalAssistant  最后一次模型的回复（真正答给用户的那条）
     * @param error           失败原因，成功为 null
     * @param steps           实际跑了几步
     */
    public record TurnResult(List<Message> messages, Message finalAssistant, String error, int steps) {
    }

    /**
     * 跑完一轮：循环直到模型不再要工具。
     *
     * @param template     请求模板（provider / model / 鉴权等），messages 与 tools 每步重填
     * @param conversation 初始消息（用户那条）
     * @param session      会话事件账本
     * @param registry     工具目录（每步拿 schema）
     * @param executor     工具执行器
     * @param deltaSink    正文增量回调（SSE chunk 帧）
     * @param reasoningSink 思考增量回调
     * @param listener     工具生命周期回调（SSE step_break / tool_result 帧）
     */
    public TurnResult run(GenerateOptions template,
                          List<Message> conversation,
                          SessionLog session,
                          ToolRegistry registry,
                          ToolCallExecutor executor,
                          Consumer<String> deltaSink,
                          Consumer<String> reasoningSink,
                          ToolLifecycleListener listener) {
        return run(template, template.system(), conversation, session, registry, executor,
                deltaSink, reasoningSink, listener);
    }

    /**
     * 跑完一轮，并指定本轮的 system 提示词。
     *
     * <p>为什么要单独传 system 而不是改 template：template 是「渠道配置」（provider/model/鉴权），
     * 它在多轮之间不变；system 却每轮都可能不同——意图不同、cwd 不同。
     * 把两者分开，模板才能被复用而不被污染。</p>
     *
     * <p>turn 号从事件账本里推出来（已有几个 turnEnd 就是第几轮），而不是写死 1。
     * 这是多轮复用的前提：同一个 SessionLog 上第二轮如果还叫 turn=1，
     * 事件回放就分不清哪条 assistant 属于哪一轮。</p>
     */
    public TurnResult run(GenerateOptions template,
                          String systemPrompt,
                          List<Message> conversation,
                          SessionLog session,
                          ToolRegistry registry,
                          ToolCallExecutor executor,
                          Consumer<String> deltaSink,
                          Consumer<String> reasoningSink,
                          ToolLifecycleListener listener) {
        List<Message> messages = new ArrayList<>(conversation);
        MessageSource.ModelMessageSource source =
                new MessageSource.ModelMessageSource(template.provider(), template.model());
        long turn = nextTurn(session);

        for (int step = 1; step <= MAX_STEPS; step++) {
            session.append(SessionEventFactory.stepStart(turn, step));

            // ── Reason：请求模型（带工具清单 + 至今全部上下文）──────────
            BlockAssembler assembler = new BlockAssembler();
            String streamError = collectStream(
                    withStep(template, systemPrompt, messages, registry), assembler, session, turn, step,
                    deltaSink, reasoningSink);

            if (streamError != null) {
                // 失败也把这条（可能为空的）assistant 消息记下来：对话历史里必须有个“模型说过话”的位置
                Message failedAssistant = assembler.message(source);
                messages.add(failedAssistant);
                session.append(SessionEventFactory.assistantMessage(
                        turn, step, failedAssistant, assembler.usage()));
                session.append(SessionEventFactory.stepEnd(turn, step));
                session.append(SessionEventFactory.turnEnd(new TurnEndReason.Error(streamError, "LLM_ERROR")));
                return new TurnResult(messages, failedAssistant, streamError, step);
            }

            Message assistant = assembler.message(source);
            // 空内容 + 空工具 = 模型真的什么都没说，当成失败处理，避免死循环
            if (assistant.content().isEmpty() && step == 1) {
                session.append(SessionEventFactory.stepEnd(turn, step));
                session.append(SessionEventFactory.turnEnd(
                        new TurnEndReason.Error("模型未返回任何内容", "EMPTY_RESPONSE")));
                return new TurnResult(messages, null, "模型未返回任何内容", step);
            }

            messages.add(assistant);
            session.append(SessionEventFactory.assistantMessage(turn, step, assistant, assembler.usage()));

            // ── Act：模型想调工具吗？───────────────────────────────────
            List<ToolCallBlock> calls = toolCallsOf(assistant);
            if (calls.isEmpty()) {
                session.append(SessionEventFactory.stepEnd(turn, step));
                session.append(SessionEventFactory.turnEnd(new TurnEndReason.Completed()));
                return new TurnResult(messages, assistant, null, step);
            }

            // ── Observe：执行每个工具，结果作为 tool 消息回填上下文 ──────
            for (ToolCallBlock call : calls) {
                ToolResultBlock result = executor.execute(turn, step, call, listener);
                messages.add(Message.createToolResult(call.id(), result.content(), result.isError()));
            }
            session.append(SessionEventFactory.stepEnd(turn, step));

            if (step == MAX_STEPS) {
                String reason = "达到最大步数 " + MAX_STEPS + "，强制结束本轮";
                session.append(SessionEventFactory.turnEnd(
                        new TurnEndReason.Error(reason, "MAX_STEPS")));
                return new TurnResult(messages, assistant, reason, step);
            }
        }

        // 理论上走不到：循环内每个分支都有 return
        return new TurnResult(messages, null, "未知错误", MAX_STEPS);
    }

    /**
     * 订阅一次模型流，收齐增量。
     *
     * @return 失败原因（订阅异常 / Finish(Error)），成功返回 null
     */
    private String collectStream(GenerateOptions options,
                                 BlockAssembler assembler,
                                 SessionLog session,
                                 long turn,
                                 long step,
                                 Consumer<String> deltaSink,
                                 Consumer<String> reasoningSink) {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> subscribeError = new AtomicReference<>();

        llmRuntimePort.stream(options).subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(StreamChunk item) {
                assembler.push(item);
                if (item instanceof StreamChunk.TextDelta td && !td.text().isEmpty()) {
                    session.append(SessionEventFactory.assistantChunk(turn, step, td.text(), "text-delta"));
                    deltaSink.accept(td.text());
                } else if (item instanceof StreamChunk.ReasoningDelta rd && !rd.text().isEmpty()) {
                    session.append(SessionEventFactory.assistantChunk(turn, step, rd.text(), "reasoning-delta"));
                    reasoningSink.accept(rd.text());
                }
                // ToolCallDelta 不进 SSE：它是给 assembler 拼 ToolCallBlock 用的原料
            }

            @Override
            public void onError(Throwable throwable) {
                subscribeError.set(throwable);
                done.countDown();
            }

            @Override
            public void onComplete() {
                done.countDown();
            }
        });

        try {
            done.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            subscribeError.compareAndSet(null, e);
        }

        Throwable error = subscribeError.get();
        if (error != null) {
            String message = error.getMessage() != null ? error.getMessage() : error.getClass().getSimpleName();
            return "调用模型失败：" + message;
        }
        if (assembler.finish() instanceof FinishReason.Error failed) {
            return "模型调用失败：" + failed.failure().message();
        }
        return null;
    }

    /** 用本步的上下文与工具清单重建请求参数（其余配置沿用模板）。 */
    private static GenerateOptions withStep(GenerateOptions template, String systemPrompt,
                                            List<Message> messages, ToolRegistry registry) {
        return new GenerateOptions(
                template.provider(),
                template.model(),
                template.reasoningEffort(),
                messages,
                systemPrompt == null ? template.system() : systemPrompt,
                registry.schemas(),
                template.temperature(),
                template.maxTokens(),
                template.stop(),
                template.sessionId(),
                template.purpose(),
                template.baseUrl(),
                template.apiKey(),
                template.protocol());
    }

    /**
     * 下一轮的 turn 号 = 已有 turnEnd 数量 + 1。
     *
     * <p>从账本推导而不是由调用方传：调用方可能会算错（比如重试时忘了加），
     * 而账本里的事件是既成事实，它不会撒谎。代价是每轮开头扫一遍事件列表——
     * 一轮对话的事件量在千级，扫一遍可以忽略。</p>
     *
     * <p>public 是因为 Dispatch 节点写 userMessage 事件时也要用同一个 turn 号：
     * 两处各算各的，一旦口径不同（比如一处算 turnEnd、一处算 turnStart），
     * 事件回放就会把用户消息归到错误的轮次里。</p>
     */
    public static long nextTurn(SessionLog session) {
        long completed = 0;
        for (SessionEvent event : session.events()) {
            if (event instanceof SessionEvent.TurnEnd) {
                completed++;
            }
        }
        return completed + 1;
    }

    private static List<ToolCallBlock> toolCallsOf(Message assistant) {
        List<ToolCallBlock> calls = new ArrayList<>();
        for (ContentBlock block : assistant.content()) {
            if (block instanceof ToolCallBlock call) {
                calls.add(call);
            }
        }
        return calls;
    }
}
