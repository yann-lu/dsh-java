package cn.xiaofuge.deepseek.harness.infrastructure.config;

import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.fasterxml.jackson.databind.ObjectMapper;

import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelPreset;
import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelPresets;
import cn.xiaofuge.deepseek.harness.domain.agent.service.run.RuntimeApprovalBroker;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.LlmAdapter;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.ResolvedRetryPolicy;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.LlmErrorCodes;
import cn.xiaofuge.deepseek.harness.domain.jobs.IJobRegistryService;
import cn.xiaofuge.deepseek.harness.domain.jobs.adapter.repository.IJobRegistryRepository;
import cn.xiaofuge.deepseek.harness.domain.jobs.service.JobRegistryService;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.adapter.port.IPluginRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.schedule.adapter.repository.IScheduleRepository;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginConfigStore;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginEventBus;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.AcpSubagentProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.ClaudeCodeSubagentProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.CodexSubagentProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.ForkInProcessProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SpawnInProcessProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SubagentRegistry;
import cn.xiaofuge.deepseek.harness.domain.skill.ISkillService;
import cn.xiaofuge.deepseek.harness.domain.skill.service.SkillService;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.skill.FilesystemSkillProviderPort;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.NodeBridgeRuntimeManager;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.CompositePluginRuntimePort;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.java.JavaPluginRuntimeManager;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.java.InMemoryPluginConfigStore;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.java.InProcessPluginEventBus;
import cn.xiaofuge.deepseek.harness.domain.workflow.adapter.port.IWorkflowEnginePort;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.schedule.InMemoryScheduleRepository;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.workflow.LocalWorkflowEnginePort;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.AgentModelSettingResolver;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.ISessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.terminal.adapter.port.ITerminalPort;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.jobs.InMemoryJobRegistryRepository;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.terminal.LocalTerminalPort;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookService;
import cn.xiaofuge.deepseek.harness.domain.tool.service.PermissionMatrix;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.eventstore.JdbcSessionEventStore;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm.InMemoryLlmRuntimePort;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm.LlmAdapterFactory;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm.deepseek.DeepSeekAdapter;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm.deepseek.DeepSeekAdapterOptions;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm.deepseek.DirectSeekCatalogModel;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.SessionEventMapper;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.SessionHeaderMapper;

/**
 * 基础设施装配配置。
 * <p>
 * 职责：把领域层端口与基础设施实现绑定，为触发层/用例层提供可注入的运行时依赖。
 * 当前阶段装配：大模型运行时、会话事件存储、以及第 06 站的审批矩阵 / 审批中转站 / Hook 注册表。
 *
 * @author luyan
 */
@Configuration
@EnableConfigurationProperties({ApprovalSettings.class, SandboxSettings.class, AuthSettings.class})
public class HarnessApplicationConfig {

    /**
     * 装配 DeepSeek 适配器。
     * <p>流程：读取 {@code harness.llm.deepseek.*} 配置 → 构造模型目录与重试策略 →
     * 组装 OpenAI 兼容协议的适配器实例。</p>
     */
    @Bean
    public DeepSeekAdapter deepSeekAdapter(
            ObjectMapper objectMapper,
            @Value("${harness.llm.deepseek.base-url}") String baseUrl,
            @Value("${harness.llm.deepseek.api-key}") String apiKey,
            @Value("${harness.llm.deepseek.max-tokens}") int maxTokens,
            @Value("${harness.llm.deepseek.context-window}") int contextWindow,
            @Value("${harness.llm.deepseek.default-model}") String defaultModel
    ) {
        List<DirectSeekCatalogModel> models = List.of(
                new DirectSeekCatalogModel(defaultModel, defaultModel, null, contextWindow, maxTokens)
        );
        ResolvedRetryPolicy retryPolicy = new ResolvedRetryPolicy.Normal(
                500, 10_000, 0.1, 2, LlmErrorCodes.DEFAULT_RETRYABLE_CODES
        );
        DeepSeekAdapterOptions options = new DeepSeekAdapterOptions(
                baseUrl,
                apiKey,
                maxTokens,
                contextWindow,
                DeepSeekAdapter.DEFAULT_STREAM_IDLE_TIMEOUT_MS,
                models,
                retryPolicy
        );
        return new DeepSeekAdapter(options, objectMapper);
    }

    /**
     * 装配大模型运行时端口。
     * <p>流程：把 Spring 容器中所有 {@link LlmAdapter} 实现按 {@code providerId}
     * 注册进内存路由表，后续 {@code stream} 调用即可按 provider 路由到对应适配器。</p>
     */
    @Bean
    public ILlmRuntimePort llmRuntimePort(List<LlmAdapter> adapters, LlmAdapterFactory llmAdapterFactory) {
        InMemoryLlmRuntimePort runtime = new InMemoryLlmRuntimePort();
        for (LlmAdapter adapter : adapters) {
            runtime.registerAdapter(adapter.providerId(), adapter);
        }
        for (ChannelPreset preset : ChannelPresets.all()) {
            if (!runtime.hasAdapter(preset.id())) {
                runtime.registerAdapter(preset.id(), llmAdapterFactory.create(preset.id()));
            }
        }
        runtime.setFallbackFactory(llmAdapterFactory::create);
        return runtime;
    }

    /**
     * 装配会话事件存储（第 07 站：JDBC 实现）。
     *
     * <p>接口没变、领域与用例没变——第 03 站把「只面向端口编程」定下来，
     * 换实现只需要改这一行。单测仍可用 {@code InMemorySessionEventStore}。</p>
     */
    @Bean
    public ISessionEventStore sessionEventStore(SessionEventMapper eventMapper,
                                                SessionHeaderMapper headerMapper) {
        return new JdbcSessionEventStore(eventMapper, headerMapper);
    }

    /**
     * 权限矩阵：从 {@code harness.approval.required-tools} 读出「哪些工具需要问人」。
     *
     * <p>做成 Bean 而不是在注册表里直接读配置，是为了让注册表（领域服务）保持
     * 零 Spring：它只认识 {@link PermissionMatrix} 这个值对象，
     * 单测里直接 {@code new PermissionMatrix(Set.of("shell_execute"))} 就能用。</p>
     */
    @Bean
    public PermissionMatrix permissionMatrix(ApprovalSettings settings) {
        return PermissionMatrix.of(settings.requiredTools());
    }

    /**
     * 审批中转站。必须是<b>单例</b>：Agent 线程在那里挂起，HTTP 线程在另一边裁决，
     * 两个线程必须看到同一张待办表。
     */
    @Bean
    public RuntimeApprovalBroker runtimeApprovalBroker(ApprovalSettings settings) {
        return new RuntimeApprovalBroker(settings.runtimeTimeoutMs());
    }

    /**
     * Hook 注册表。单例、无状态（只存一组 handler），所有会话共享。
     *
     * <p>现在没有任何 handler；第 12 站的插件会在启动时往这里注册。
     * 空注册表的行为是「全部放行」，所以现在挂上去对第 05 站没有影响。</p>
     */
    @Bean
    public HookService hookService() {
        return new HookService();
    }

    /** 任务持久化端口（第 08 站）：JdbcTaskRepository 负责两处小事务与 CAS 状态迁移。 */
    @Bean
    public cn.xiaofuge.deepseek.harness.domain.task.adapter.repository.ITaskRepository taskRepository(
            cn.xiaofuge.deepseek.harness.infrastructure.dao.TaskRepositoryMapper mapper,
            ObjectMapper objectMapper,
            @Value("${harness.llm.deepseek.default-model:deepseek-v4.1-flash}") String defaultModel) {
        return new cn.xiaofuge.deepseek.harness.infrastructure.adapter.task.JdbcTaskRepository(
                mapper, objectMapper, defaultModel);
    }

    // ── 第 11 站：终端与后台任务 ──────────────────────────────────

    /** 本地终端端口：常驻 shell 会话，默认工作目录来自 harness.terminal.default-cwd。 */
    @Bean
    public ITerminalPort terminalPort(@Value("${harness.terminal.default-cwd:${user.dir}}") String defaultCwd) {
        return new LocalTerminalPort(defaultCwd);
    }

    /** 后台任务仓储（内存版；重启即丢）。 */
    @Bean
    public IJobRegistryRepository jobRegistryRepository() {
        return new InMemoryJobRegistryRepository();
    }

    /** 后台任务注册表：进程关闭时取消所有仍运行的任务并停掉线程池。 */
    @Bean(destroyMethod = "close")
    public IJobRegistryService jobRegistryService(IJobRegistryRepository repository) {
        return new JobRegistryService(repository);
    }

    // ── 第 12 站：调度仓储与本地工作流引擎 ─────────────────────────

    @Bean
    public IScheduleRepository scheduleRepository() {
        return new InMemoryScheduleRepository();
    }

    @Bean
    public IWorkflowEnginePort workflowEnginePort(ILlmRuntimePort llmRuntimePort,
                                                  AgentModelSettingResolver modelSettingResolver) {
        return new LocalWorkflowEnginePort(llmRuntimePort, modelSettingResolver);
    }

    // ── 第 13 站：Java 插件运行时 ──────────────────────────────────

    @Bean
    public PluginConfigStore pluginConfigStore() {
        return new InMemoryPluginConfigStore();
    }

    @Bean
    public PluginEventBus pluginEventBus() {
        return new InProcessPluginEventBus();
    }

    @Bean
    public JavaPluginRuntimeManager javaPluginRuntimeManager(InMemoryToolRegistry pluginToolRegistry,
                                                             HookService hookService,
                                                             SystemPromptAssembler promptAssembler,
                                                             PluginConfigStore pluginConfigStore,
                                                             PluginEventBus pluginEventBus) {
        return new JavaPluginRuntimeManager(pluginToolRegistry, hookService, promptAssembler,
                pluginConfigStore, pluginEventBus);
    }

    @Bean
    public NodeBridgeRuntimeManager nodeBridgeRuntimeManager(InMemoryToolRegistry pluginToolRegistry,
                                                             HookService hookService,
                                                             SystemPromptAssembler promptAssembler,
                                                             PluginConfigStore pluginConfigStore,
                                                             PluginEventBus pluginEventBus) {
        return new NodeBridgeRuntimeManager(pluginToolRegistry, hookService, promptAssembler,
                pluginConfigStore, pluginEventBus);
    }

    @Bean
    @org.springframework.context.annotation.Primary
    public IPluginRuntimePort pluginRuntimePort(JavaPluginRuntimeManager javaPluginRuntimeManager,
                                                NodeBridgeRuntimeManager nodeBridgeRuntimeManager) {
        return new CompositePluginRuntimePort(javaPluginRuntimeManager, nodeBridgeRuntimeManager);
    }

    // ── 第 14 站：Skills 与 MCP 运行时 ─────────────────────────────

    @Bean
    public ISkillService skillService(
            @Value("${harness.extensions.skills.roots:./skills}") String roots) {
        java.util.List<String> rootList = java.util.Arrays.stream(roots.split(","))
                .map(String::trim).filter(s -> !s.isBlank()).toList();
        return new SkillService(new FilesystemSkillProviderPort(rootList));
    }

}
