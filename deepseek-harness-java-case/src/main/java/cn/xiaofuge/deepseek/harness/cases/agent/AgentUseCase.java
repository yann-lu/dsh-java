package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentToolCallEventResponseDTO;
import cn.xiaofuge.deepseek.harness.cases.config.LlmRequestTemplateProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentIntentClassifier;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentRunRegistry;
import cn.xiaofuge.deepseek.harness.domain.agent.service.ConversationHistory;
import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.ISessionEventStore;
import io.micrometer.common.util.StringUtils;
import org.springframework.stereotype.Service;

import java.util.function.Consumer;

/**
 * Agent 对话用例：对外两个入口，内部全部委托给策略树管线。
 *
 * <p>这个类是第 05 站改造的结果。第 04 站它自己拼 SessionLog、自己 new 工具注册表、
 * 自己调 ReAct 循环——一个方法两百行，改一处流程要动十行。现在它只剩三件事：</p>
 * <ol>
 *   <li>参数校验（入口职责，不该让管线关心 HTTP 层传了什么）</li>
 *   <li>选管线（阻塞 or 流式）</li>
 *   <li>执行</li>
 * </ol>
 *
 * <p><b>为什么保留这一个薄壳，而不是让 Controller 直接调工厂</b>：用例是「业务动作的命名」。
 * {@code sendMessage} 表达「发一条消息」；{@code factory.streamingPipeline(...).execute(...)}
 * 表达的是「装配一条管线再跑」——后者是实现细节。多一层薄壳，换来 Controller 读起来像业务。</p>
 *
 * <p><b>注意仍然阻塞</b>：流式体现在 sink 的实时回调，而不是返回时机；
 * 调用方必须自己放到工作线程（见 {@code AgentStreamApi}）。</p>
 *
 * @author luyan
 */
@Service
public class AgentUseCase {

    private final AgentMessageFactory messageFactory;

    public AgentUseCase(AgentMessageFactory messageFactory) {
        this.messageFactory = messageFactory;
    }

    /**
     * 测试/嵌入式专用的便捷构造：用默认的领域服务拼一个工厂。
     *
     * <p>为什么不留在生产代码里给 Spring 用：{@link LlmRequestTemplateProvider} 靠
     * {@code @Value} 拿配置，手工 new 出来必须显式喂值。生产路径走容器注入，
     * 这里是给单测省一个 Spring 容器用的——两者行为差异越少，测试才越可信，
     * 所以这里的默认值刻意与 {@code harness.yml} 的兜底值一致。</p>
     */
    public static AgentUseCase forTest(ILlmRuntimePort llmRuntimePort,
                                       ISessionEventStore sessionEventStore,
                                       String baseUrl,
                                       String apiKey,
                                       String model) {
        LlmRequestTemplateProvider templateProvider = LlmRequestTemplateProvider.forTest(baseUrl, apiKey, model);
        AgentMessageFactory factory = new AgentMessageFactory(
                new AgentRunRegistry(),
                sessionEventStore,
                llmRuntimePort,
                templateProvider,
                new SystemPromptAssembler(),
                new AgentIntentClassifier(),
                new ConversationHistory());
        return new AgentUseCase(factory);
    }

    /** 一次性对话：等模型答完再返回。 */
    public AgentMessageResponseDTO sendMessage(AgentMessageRequestDTO request) {
        validate(request);
        return messageFactory.pipeline().execute(request);
    }

    /**
     * 流式对话：增量到达时实时交给 sink。
     *
     * <p>sink 契约（与 trigger 层 SSE 帧一一对应）：</p>
     * <ul>
     *   <li>{@code deltaSink}：正文增量 → {@code chunk} 帧</li>
     *   <li>{@code reasoningSink}：思考增量 → {@code reasoning} 帧</li>
     *   <li>{@code toolCallSink}：工具卡片 → {@code step_break} / {@code tool_result} 帧</li>
     *   <li>{@code finishSink}：本轮收尾 → {@code finish} 帧</li>
     * </ul>
     */
    public AgentMessageResponseDTO sendMessageStreaming(
            AgentMessageRequestDTO request,
            Consumer<String> deltaSink,
            Consumer<String> reasoningSink,
            Consumer<AgentToolCallEventResponseDTO> toolCallSink,
            Runnable finishSink) {
        validate(request);
        return messageFactory.streamingPipeline(deltaSink, reasoningSink, toolCallSink, finishSink)
                .execute(request);
    }

    /**
     * 参数校验。
     *
     * <p>DTO 的紧凑构造器已经查过「非空」，这里再查一次是刻意的重复：
     * 用例可能被非 HTTP 入口调用（定时任务、另一个 Agent），那些路径不经过 DTO 校验。</p>
     */
    private static void validate(AgentMessageRequestDTO request) {
        if (request == null) {
            throw new IllegalArgumentException("请求不能为空");
        }
        if (StringUtils.isBlank(request.agentId()) || StringUtils.isBlank(request.message())) {
            throw new IllegalArgumentException("agentId、message不能为空");
        }
    }
}
