package cn.xiaofuge.deepseek.harness.infrastructure.adapter.workflow;

import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentOptions;
import cn.xiaofuge.deepseek.harness.domain.agent.service.run.ReactLoopAgent;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.AgentModelSettingResolver;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.ToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolCallExecutor;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolLifecycleListener;
import cn.xiaofuge.deepseek.harness.domain.workflow.adapter.port.IWorkflowEnginePort;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowRun;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowStartRequest;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj.WorkflowResult;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * 本地工作流引擎：在后台线程里用 {@link ReactLoopAgent} 执行一次提示词工作流。
 *
 * <p>当前阶段是单 Agent 的最小实现：把启动请求里的 script/prompt 当成用户消息跑一轮，
 * 收集模型增量输出作为工作流返回值；取消由 {@link WorkflowRun#cancel} 让结果 future
 * 立即以 CANCELLED 收敛。</p>
 *
 * @author luyan
 */
public class LocalWorkflowEnginePort implements IWorkflowEnginePort {

    private final ILlmRuntimePort llmRuntimePort;
    private final AgentModelSettingResolver modelSettingResolver;

    public LocalWorkflowEnginePort(ILlmRuntimePort llmRuntimePort,
                                   AgentModelSettingResolver modelSettingResolver) {
        this.llmRuntimePort = llmRuntimePort;
        this.modelSettingResolver = modelSettingResolver;
    }

    @Override
    public WorkflowRun start(WorkflowStartRequest request) {
        String runId = "wf_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        CompletableFuture<WorkflowResult> future = CompletableFuture.supplyAsync(() -> execute(runId, request));
        return new WorkflowRun(runId, request.meta(), future);
    }

    private WorkflowResult execute(String runId, WorkflowStartRequest request) {
        String prompt = request.script();
        if (prompt == null || prompt.isBlank()) {
            return WorkflowResult.error("workflow prompt must not be blank", 0);
        }
        try {
            AgentOptions options = modelSettingResolver.resolve(null, null);
            GenerateOptions template = new GenerateOptions(
                    options.provider(),
                    options.model(),
                    "medium",
                    List.of(),
                    "You are a workflow executor. Follow the user's prompt and produce a concise, structured answer.",
                    null,
                    0.7,
                    options.maxTokens(),
                    null,
                    runId,
                    "workflow",
                    options.baseUrl(),
                    options.apiKey(),
                    options.protocol());

            SessionLog session = new SessionLog(runId);
            Message userMessage = Message.createUser(
                    List.of(new TextBlock(prompt)), new MessageSource.UserResources());
            ToolRegistry registry = new InMemoryToolRegistry();
            ToolCallExecutor executor = new ToolCallExecutor(registry, session, 120_000L);
            StringBuilder output = new StringBuilder();

            ReactLoopAgent.TurnResult result = new ReactLoopAgent(llmRuntimePort).run(
                    template,
                    template.system(),
                    List.of(userMessage),
                    session,
                    registry,
                    executor,
                    output::append,
                    text -> {
                    },
                    ToolLifecycleListener.NOOP);
            if (result.error() != null) {
                return WorkflowResult.error(result.error(), result.steps());
            }
            return WorkflowResult.completed(output.toString(), 1);
        } catch (RuntimeException e) {
            return WorkflowResult.error(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(), 0);
        }
    }
}
