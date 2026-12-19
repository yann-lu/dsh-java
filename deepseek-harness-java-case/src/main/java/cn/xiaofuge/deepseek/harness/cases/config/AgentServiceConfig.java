package cn.xiaofuge.deepseek.harness.cases.config;

import cn.xiaofuge.deepseek.harness.cases.agent.AgentUseCase;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentIntentClassifier;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentRunRegistry;
import cn.xiaofuge.deepseek.harness.domain.agent.service.ConversationHistory;
import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.AcpSubagentProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.ClaudeCodeSubagentProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.CodexSubagentProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.ForkInProcessProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SpawnInProcessProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SubagentRegistry;
import cn.xiaofuge.deepseek.harness.domain.skill.ISkillService;
import cn.xiaofuge.deepseek.harness.domain.agent.service.compaction.BasicCompactionEngine;
import cn.xiaofuge.deepseek.harness.domain.agent.service.compaction.ConversationSummarizer;
import cn.xiaofuge.deepseek.harness.domain.agent.service.compaction.LlmConversationSummarizer;
import cn.xiaofuge.deepseek.harness.domain.agent.service.run.RuntimeApprovalBroker;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.jobs.IJobRegistryService;
import cn.xiaofuge.deepseek.harness.domain.plan.service.PlanModeService;
import cn.xiaofuge.deepseek.harness.domain.terminal.adapter.port.ITerminalPort;
import cn.xiaofuge.deepseek.harness.domain.terminal.service.TerminalService;
import cn.xiaofuge.deepseek.harness.domain.tool.service.SessionToolServices;
import cn.xiaofuge.deepseek.harness.domain.session.conversation.ConversationQueryService;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.ISessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookService;
import cn.xiaofuge.deepseek.harness.domain.tool.sandbox.SandboxMode;
import cn.xiaofuge.deepseek.harness.domain.tool.service.PermissionMatrix;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 用例层的领域服务装配。
 *
 * <p>这四个类都<b>不是</b> Spring 组件：它们是领域服务，刻意不带注解，
 * 这样单测可以直接 {@code new} 一个来用，不需要起容器。
 * 注解只出现在这一层配置里，把「领域对象的创建」和「框架的装配」隔开。</p>
 *
 * <p>如果哪天要换一个提示词装配策略（比如按租户不同的身份描述），
 * 改的是这里的一行 {@code @Bean}，而不是给领域类加一层 if。</p>
 *
 * @author luyan
 */
@Configuration
public class AgentServiceConfig {

    /**
     * Agent 实例注册表。
     *
     * <p>必须是<b>单例</b>：它的存在意义就是跨请求保存实例。如果每个请求 new 一个，
     * 多轮对话就退化成第 04 站的样子——每轮都是新的 SessionLog。</p>
     *
     * <p>第 06 站起它还要拿到审批矩阵、审批中转站、Hook 注册表和默认沙箱模式：
     * 这些都是「工具环境」的组成部分，跟着实例一起装配。</p>
     */
    @Bean
    public AgentRunRegistry agentRunRegistry(PermissionMatrix permissionMatrix,
                                            RuntimeApprovalBroker approvalBroker,
                                            HookService hookService,
                                            SessionToolServices sessionToolServices,
                                            cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry pluginToolRegistry,
                                            @Value("${harness.sandbox.default-mode:WORKSPACE_WRITE}") String sandboxMode) {
        return new AgentRunRegistry(pluginToolRegistry, permissionMatrix, approvalBroker, hookService,
                SandboxMode.from(sandboxMode), sessionToolServices);
    }

    @Bean
    public cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry pluginToolRegistry() {
        return new cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry();
    }

    @Bean
    public cn.xiaofuge.deepseek.harness.domain.plugin.registry.service.PluginRegistryService pluginRegistryService(
            cn.xiaofuge.deepseek.harness.domain.plugin.registry.adapter.port.IPluginRuntimePort runtimePort) {
        return new cn.xiaofuge.deepseek.harness.domain.plugin.registry.service.PluginRegistryService(runtimePort);
    }

    @Bean
    public TerminalService terminalService(ITerminalPort terminalPort) {
        return new TerminalService(terminalPort);
    }

    // ── 第 12 站：目标、计划、待办、工作流、调度 ──────────────────

    @Bean
    public cn.xiaofuge.deepseek.harness.domain.goal.service.GoalService goalService(
            cn.xiaofuge.deepseek.harness.domain.goal.adapter.repository.IGoalRepository goalRepository,
            @Value("${harness.goal.default-max-rounds:256}") int defaultMaxRounds) {
        return new cn.xiaofuge.deepseek.harness.domain.goal.service.GoalService(goalRepository, defaultMaxRounds);
    }

    @Bean
    public cn.xiaofuge.deepseek.harness.domain.todo.service.TodoWriteService todoWriteService() {
        return new cn.xiaofuge.deepseek.harness.domain.todo.service.TodoWriteService();
    }

    @Bean
    public PlanModeService planModeService() {
        return new PlanModeService();
    }

    @Bean
    public cn.xiaofuge.deepseek.harness.domain.schedule.service.ScheduleService scheduleService(
            cn.xiaofuge.deepseek.harness.domain.schedule.adapter.repository.IScheduleRepository repository) {
        return new cn.xiaofuge.deepseek.harness.domain.schedule.service.ScheduleService(repository);
    }

    @Bean
    public SessionToolServices sessionToolServices(
            ITerminalPort terminalPort,
            IJobRegistryService jobRegistryService,
            cn.xiaofuge.deepseek.harness.domain.goal.IGoalQueryService goalQueryService,
            cn.xiaofuge.deepseek.harness.domain.goal.IGoalCommandService goalCommandService,
            cn.xiaofuge.deepseek.harness.domain.todo.service.TodoWriteService todoWriteService,
            PlanModeService planModeService,
            cn.xiaofuge.deepseek.harness.domain.schedule.IScheduleService scheduleService,
            ISkillService skillService) {
        return new SessionToolServices(terminalPort, jobRegistryService, goalQueryService, goalCommandService,
                todoWriteService, planModeService, scheduleService, skillService);
    }

    @Bean
    public SubagentRegistry subagentRegistry(
            ILlmRuntimePort llmRuntimePort,
            cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.AgentModelSettingResolver resolver,
            @Value("${harness.subagent.claude-code.command:${HARNESS_CLAUDE_CODE_COMMAND:}}") String claudeCommand,
            @Value("${harness.subagent.codex.command:${HARNESS_CODEX_COMMAND:}}") String codexCommand,
            @Value("${harness.acp.command:${HARNESS_ACP_COMMAND:}}") String acpCommand) {
        SubagentRegistry registry = new SubagentRegistry();
        registry.register(new SpawnInProcessProvider(llmRuntimePort, resolver));
        registry.register(new ForkInProcessProvider(llmRuntimePort, resolver));
        registry.register(new ClaudeCodeSubagentProvider(claudeCommand));
        registry.register(new CodexSubagentProvider(codexCommand));
        registry.register(new AcpSubagentProvider(acpCommand));
        return registry;
    }

    @Bean
    public cn.xiaofuge.deepseek.harness.domain.workflow.service.WorkflowService workflowService(
            cn.xiaofuge.deepseek.harness.domain.workflow.adapter.port.IWorkflowEnginePort enginePort) {
        return new cn.xiaofuge.deepseek.harness.domain.workflow.service.WorkflowService(enginePort);
    }

    @Bean
    public AgentIntentClassifier agentIntentClassifier() {
        return new AgentIntentClassifier();
    }

    @Bean
    public SystemPromptAssembler systemPromptAssembler() {
        return new SystemPromptAssembler();
    }

    @Bean
    public ConversationHistory conversationHistory() {
        return new ConversationHistory();
    }

    /**
     * 压缩引擎（第 07 站）：只看阈值与保留比例，不调模型。
     *
     * <p>阈值来自 {@code harness.agent.compaction.*}，默认 100000 tokens / 最少 6 条。
     * 判断是纯计算，所以它可以在每次请求前无成本地跑一遍。</p>
     */
    @Bean
    public BasicCompactionEngine basicCompactionEngine(
            @Value("${harness.agent.compaction.pressure-threshold-tokens:100000}") int pressureThresholdTokens,
            @Value("${harness.agent.compaction.min-messages-to-compact:6}") int minMessagesToCompact) {
        return new BasicCompactionEngine(pressureThresholdTokens, minMessagesToCompact);
    }

    /**
     * 摘要器：复用主链路的模型端口，走一次「不带工具」的纯文本请求。
     */
    @Bean
    public ConversationSummarizer conversationSummarizer(ILlmRuntimePort llmRuntimePort,
                                                         LlmRequestTemplateProvider templateProvider) {
        return new LlmConversationSummarizer(llmRuntimePort, templateProvider.defaultTemplate());
    }

    /** 控制台查询服务（只读，走同一个事件存储端口）。 */
    @Bean
    public ConversationQueryService conversationQueryService(ISessionEventStore eventStore) {
        return new ConversationQueryService(eventStore);
    }

    // ── 第 08 站：任务生命周期 ─────────────────────────────────────

    /** 任务执行端口：复用 Agent 链路跑任务的 prompt。 */
    @Bean
    public cn.xiaofuge.deepseek.harness.domain.task.execution.adapter.port.ITaskExecutionPort taskExecutionPort(
            AgentUseCase agentUseCase,
            @Value("${harness.agent.default-cwd:${user.dir}}") String defaultCwd) {
        return new cn.xiaofuge.deepseek.harness.cases.task.AgentTaskExecutionPort(agentUseCase, defaultCwd);
    }

    @Bean
    public cn.xiaofuge.deepseek.harness.domain.task.service.HarnessExecutionService harnessExecutionService(
            cn.xiaofuge.deepseek.harness.domain.task.adapter.repository.ITaskRepository taskRepository,
            cn.xiaofuge.deepseek.harness.domain.task.execution.adapter.port.ITaskExecutionPort executionPort) {
        return new cn.xiaofuge.deepseek.harness.domain.task.service.HarnessExecutionService(
                taskRepository, executionPort);
    }

    @Bean
    public cn.xiaofuge.deepseek.harness.domain.task.service.TaskSubmissionService taskSubmissionService(
            cn.xiaofuge.deepseek.harness.domain.task.adapter.repository.ITaskRepository taskRepository,
            PermissionMatrix permissionMatrix,
            cn.xiaofuge.deepseek.harness.domain.task.service.HarnessExecutionService executionService) {
        return new cn.xiaofuge.deepseek.harness.domain.task.service.TaskSubmissionService(
                taskRepository, permissionMatrix, executionService);
    }

    @Bean
    public cn.xiaofuge.deepseek.harness.domain.task.service.TaskApprovalService taskApprovalService(
            cn.xiaofuge.deepseek.harness.domain.task.adapter.repository.ITaskRepository taskRepository,
            cn.xiaofuge.deepseek.harness.domain.task.service.HarnessExecutionService executionService) {
        return new cn.xiaofuge.deepseek.harness.domain.task.service.TaskApprovalService(
                taskRepository, executionService);
    }

    // ── 第 10 站：模型设置与渠道解析 ───────────────────────────────

    @Bean
    public cn.xiaofuge.deepseek.harness.domain.channel.service.ChannelPresetQueryService channelPresetQueryService() {
        return new cn.xiaofuge.deepseek.harness.domain.channel.service.ChannelPresetQueryService();
    }

    @Bean
    public cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.ModelSettingService modelSettingService(
            cn.xiaofuge.deepseek.harness.domain.runtime.setting.adapter.repository.IModelSettingRepository repository) {
        return new cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.ModelSettingService(repository);
    }

    @Bean
    public cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.AgentModelSettingResolver
            agentModelSettingResolver(
            cn.xiaofuge.deepseek.harness.domain.runtime.setting.IModelSettingQueryService queryService,
            @Value("${harness.llm.deepseek.default-provider:${LLM_DEFAULT_PROVIDER:deepseek}}") String fallbackProvider,
            @Value("${harness.llm.deepseek.default-model:${LLM_DEFAULT_MODEL:deepseek-v4.1-flash}}") String fallbackModel,
            @Value("${harness.llm.deepseek.base-url:http://127.0.0.1:3425/v1}") String fallbackBaseUrl,
            @Value("${harness.llm.deepseek.api-key:}") String fallbackApiKey) {
        return new cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.AgentModelSettingResolver(
                queryService, fallbackProvider, fallbackProvider, fallbackModel, fallbackBaseUrl, fallbackApiKey);
    }
}
