# 从 0 重建版 ↔ 原项目 对照表

> 用途：让本仓库和原项目能一一对应，方便两边 diff、跳转和对照学习。
>
> 规则见根目录 [`AGENTS.md`](../AGENTS.md)。

参考项目：

```text
/Users/luyan/workspace/luyan_workspace/deepseek-harness-java
```

---

## 1. 状态说明

| 状态 | 含义 |
| --- | --- |
| `same` | 类名、包路径、公共方法/字段基本一致，实现为独立从 0 编写 |
| `subset` | 结构一致，但当前阶段只实现了一部分字段/方法/枚举 |
| `simplified` | 名字/路径一致，内部实现更小 |
| `temporary` | 阶段性实现，后续会替换 |
| `missing` | 原项目有，本仓库还没写；括号里写计划阶段 |
| `copied` | 架构/管道文件，按原样拷贝（POM、配置等），不属于实现练习范围 |

---

## 2. 模块与启动

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `pom.xml`（父） | 同名 | copied | 坐标 `-zero` 后缀、版本 0.1.0；其余（Spring Boot 3.3.2 / Java 17 / 插件管理）一致 |
| 7 个模块 POM | 同名 | copied | 依赖方向一致；去掉了 types 的 SCM/发布元数据和 app 的 sample-tools-plugin（第 13 站补） |
| 全部包目录树 | 同名 | copied | 425 个目录 1:1 铺好，空目录为架构地图 |
| `app/.../resources/application.yml` 等配置 | 同名 | copied | 环境管道；api-key 走环境变量占位符 |
| `app/.../resources/schema.sql` | 同名 | copied+ | DDL 整体拷入，**增补了全部列级 COMMENT 备注**（原版只有表级 `--` 注释）；表结构/索引/种子与原版一致 |
| `app/.../resources/application.yml` | 同名 | copied+ | 环境管道；数据源改为本机 MySQL（localhost:3306），删除注释残留的示例密码 |
| `app/.../resources/static/` | 同名 | simplified | 第 09 站控制台基线：`index.html` / `app.js` / `app.css` 从零编写（原生 JS、无 CDN）；原版为 207KB 完整控制台，后续站逐站补面板 |
| `docs/rebuild-roadmap/` | 原项目同名目录 | copied | 15 站课程，从原工程拷入 |
| `scripts/` | 原项目有 scripts/ | missing | 想要启动脚本时自己写 |
| 全部 Java 源码 | — | missing | 本仓库要填的内容，逐站登记到下面各表 |

---

## 3. types 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| （待第 01 站起逐个登记） | | | |
| `domain/model/entity/ToolDefinition` | 同名 | simplified | 第 04 站：同步 `execute(Map)`；原版 `CompletableFuture<ToolExecutionResult> execute(Object, ToolRunContext)` 带并发/超时/后处理钩子 |
| `domain/model/entity/ToolExecutionResult` | 同名 | simplified | 第 04 站压成 `record(error, code, content)`；原版 sealed `Success/Failure` 带 meta、additionalContexts、concludesTurn |
| `domain/model/valobj/ToolSchema` / `ToolCallBlock` / `ToolResultBlock` | 同名 | same | 第 02 站已建，字段与原版一致 |

## 4. domain 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `domain/session/event/model/entity/SessionEvent` | 同名 | subset | 第 03 站先实现 8 个变体；ToolCall / ToolResult / TodoWrite 等后续站补 |
| `domain/session/event/model/entity/SessionLog` | 同名 | simplified | 内存 WAL：`append` 在锁内分配 seq 并按类型重建 record；`restore` 留给第 07 站；已有 `SessionLogTest` |
| `domain/session/event/model/valobj/*` | 同名 | subset | `UserMessagePayload` / `AssistantChunkPayload` / `AssistantMessagePayload` / `SurfaceOp` / `SurfaceIntent` / `TurnEndReason`；字段结构对齐原版 |
| `domain/session/event/service/SessionEventFactory` | 同名 | simplified | seq 恒填 0，由 SessionLog 统一分配；chunk kind 用 `text-delta` / `reasoning-delta` 对齐原版 |
| `domain/session/event/service/SurfaceProjector` | 同名 | simplified | 只投影 surface 事件：UserMessage / AssistantMessage → Append；chunk 不进投影（SSE 实时素材），对齐原版 |
| `domain/session/event/model/valobj/SurfaceEventType` | 同名 | same | USER_MESSAGE / ASSISTANT_MESSAGE / TOOL_RESULT，取值与原版一致 |
| `domain/session/event/adapter/repository/ISessionEventStore` + `InMemorySessionEventStore` | 同名 | simplified | 端口 + 内存实现；第 07 站换 JDBC，领域/用例零改动 |
| `domain/tool/adapter/ToolRegistry` | 同名 | simplified | 第 04 站：register / lookup / all + 默认 `schemas()`；去掉 `executionMode()`（并行判定暂不做） |
| `domain/tool/adapter/InMemoryToolRegistry` + `CompositeToolRegistry` | 原版在 `domain/agent/service/run/tool` | simplified | 第 04 站并入 `domain/tool/adapter` 减少跳转；Composite 语义不变：lookup 先 local 后 shared，all() 中 local 覆盖 shared |
| `domain/agent/model/entity/AgentRun` | 同名 | simplified | 第 05 站：实例壳（sessionId / SessionLog / cwd / 工具 / Phase / persistedSeq）。原版还有 Inbox、取消令牌、Maintenance 相位 |
| `domain/agent/model/valobj/AgentIntent` | 同名 | same | 四类 CHAT / CODE_QUESTION / TASK_EXECUTION / CLARIFICATION |
| `domain/agent/service/AgentRunRegistry` | `contract/inbound/AgentRunLifecycle` + 原版 Registry | simplified | 第 05 站：resolve / find / updateCwd / cancel / restore。`cancel` 不做线程中断（真取消在第 08 站） |
| `domain/agent/service/AgentIntentClassifier` | 同名 | simplified | 正则四类；判定顺序「整句寒暄 → 动作 → 疑问 → 兜底」 |
| `domain/agent/service/ConversationHistory` | 原版散在 run 里 | simplified | 第 05 站独立成类：事件账本 → 消息投影，含 `rebuildCompletedTurns`（截掉残缺轮次） |
| `domain/agent/service/SystemPromptAssembler` | `ScopedSystemPromptAssembler` | simplified | 三段（身份/环境/意图）+ 可注册 section；原版的 sandboxRoots 注入留到 06 站 |
| `domain/agent/service/run/ReactLoopAgent` | 同名 | simplified | 第 05 站增加 `systemPrompt` 参数与账本推导的 turn 号，支持跨轮复用 |
| `domain/tool/service/RuntimeApprovalGate` | 同名 | simplified | 第 06 站：`check` 同步阻塞 + `requiresApproval` 预判 + `allowAll()`；去掉原版的 `ask()` 默认方法与 CANCEL 独立决策 |
| `domain/tool/service/MatrixRuntimeApprovalGate` | 同名 | simplified | 第 06 站：矩阵 + 会话放行集合 + 模式；`askHandler` 为 null 时 DENY（原版同样防御） |
| `domain/tool/service/PermissionMatrix` | `task/permission` 端口 + VO + 实现 | simplified | 第 06 站压成一个 record；读配置在装配层，不做端口 |
| `domain/agent/model/valobj/ApprovalMode` | `ApprovalModeVO` | simplified | 第 06 站三档；不认识的取值回落到 REQUEST_APPROVAL |
| `domain/agent/service/run/RuntimeApprovalBroker` | 同名 | simplified | 第 06 站：待办 Map + `CompletableFuture` 阻塞等待；新增 `resolveSession` 批量裁决；去掉日志与 gateway 接口 |
| `domain/tool/hook/*` | `domain/hooks/*`（`IHookService`、`HookDialect`、`CommandHook`、`HookMatcher`、`HookOutputMerger`、`LocalShellHookRunner`、`CompositeHookService`） | simplified | 第 06 站只留 `HookPoint`/`HookDecision`/`HookEvent`/`HookOutcome`/`HookHandler`/`HookService`；砍掉协议方言与命令行执行器，保留「函数式注册 + 任一拦截 + fail-closed」 |
| `domain/tool/sandbox/SandboxMode` + `SandboxPolicy` | `domain/sandbox/*`（策略服务 + 请求/响应 VO + ExtraRoots 注册表） | simplified | 第 06 站：模式 + 可写根两样数据，判定直接进工具 |
| `domain/tool/shell/ShellRunner` + `LocalShellRunner` + `ShellResult` | `IShellExecutor` + `LocalShellExecutor` | simplified | 第 06 站抽出端口：本机/远程沙箱可替换；去掉 token 级流式与取消 |
| `domain/tool/shell/DangerousCommandGuard` | 同名 | simplified | 第 06 站：内置规则略少，额外规则大小写不敏感 |
| `domain/tool/service/ToolCallExecutor` | 同名 | simplified | 第 06 站加入 PRE/POST Hook 与审批门禁（顺序：查工具→解析→Hook→审批→执行→POST）；仍为串行、无并行调度与产物登记 |
| `domain/session/event/service/SessionEventCodec` | 原版散在 PO/JSON 转换 | simplified | 第 07 站：事件 ↔ JSON 手写编解码（十种变体），types 模块保持零 Jackson 依赖 |
| `domain/session/event/model/valobj/SessionHeader` | `harness_session_header` 行 VO | simplified | 第 07 站只留 sessionId / agentId / cwd / createdAt |
| `domain/agent/service/compaction/BasicCompactionEngine` + `CompactionPayload` + `ConversationSummarizer` + `LlmConversationSummarizer` | `BasicCompactionEngine` | simplified | 第 07 站：阈值/保留 1/4/边界 seq 计算 + 独立 LLM 摘要器；砍掉 token 计量与多策略 |
| `domain/session/conversation/ConversationQueryService` | 同名 + 多层查询接口 | simplified | 第 07 站：列表/消息/事件三个只读方法，直接基于事件存储投影 |
| `domain/agent/service/ConversationHistory` | 同名 | simplified | 第 07 站支持压缩摘要投影（最近一次摘要替代被覆盖事件） |
| `domain/session/event/adapter/repository/ISessionEventStore` | 同名 | simplified | 第 07 站加会话头读写；`listHeaders()` 保留给旧调试入口 |
| `domain/task/model/valobj/HarnessStatus` | `HarnessStatusEnumVO` | simplified | 第 08 站：六状态 + `canTransitionTo`；原版是共享 VO 枚举 |
| `domain/task/model/entity/HarnessTask` + `SubmitTaskCommand` / `TaskSubmissionResult` / `TaskExecutionResult` | `task/queue` + `submission` 各套 VO | simplified | 第 08 站收成 record |
| `domain/task/adapter/repository/ITaskRepository` | `IHarnessTaskQueueRepository` 等 | simplified | 第 08 站：`save` + `transition(from,to)` CAS + `findByStatus` |
| `domain/task/execution/adapter/port/ITaskExecutionPort` | `IModelExecutionPort` | simplified | 第 08 站：`execute(sessionId, prompt, enabledTools)`，失败收成 `TaskExecutionOutcome` |
| `domain/task/service/TaskSubmissionService` | 5 节点提交策略树 + 3 Filter + 2 策略服务 | simplified | 第 08 站：校验 / 工具解析 / 审批判定 / 落库 / 执行五步顺序代码 |
| `domain/task/service/HarnessExecutionService` | 同名 | simplified | 第 08 站：CAS 抢执行权、PENDING_APPROVAL 抛异常、失败落 FAILED、幂等 |
| `domain/task/service/TaskApprovalService` | `ApprovalCommandService` + `ApprovalQueryService` | simplified | 第 08 站：提交期审批 + 待审批列表 |
| `domain/channel/model/valobj/AuthScheme` / `ChannelPreset` / `ChannelPresetVO` / `ChannelPresets` + `ChannelPresetQueryService` | 同名 | same | 第 10 站：12 个内置模板（OpenAI/Gemini/Grok/DeepSeek/通义/GLM/豆包/Kimi/硅基/Anthropic/Ollama/custom）与模板查询服务；模板只做快捷填充，不落库 |
| `domain/runtime/setting/model/entity/ModelSettingEntity` + `ModelSettingVO` + `IModelSettingRepository` / `IModelSettingQueryService` / `IModelSettingCommandService` + `ModelSettingService` | 同名 | same | 第 10 站：渠道 CRUD 与「全局唯一 active」不变量；停用/删除 active 时自动选下一个启用渠道，激活禁用渠道抛错 |
| `domain/runtime/setting/service/AgentModelSettingResolver` + `domain/agent/model/entity/AgentOptions` | 同名 | simplified | 第 10 站：请求显式 channelCode → 数据库 active → 文件兜底；`AgentOptions` 去掉 `ApprovalModeVO`（本仓库审批模式走请求参数，另行处理） |
| `domain/terminal/*` | 同名 | same | 第 11 站：状态/快照/结果 VO + `ITerminalPort` / 命令与查询服务接口 + `TerminalService`（零 Spring，装配在 case 配置） |
| `domain/jobs/*` | 同名 | same | 第 11 站：`IJobRegistryService` / `IJobRegistryRepository` / `JobRecord` / `JobStart` / `JobSnapshot` / `JobStatus` / `JobOutcome` + `JobRegistryService`；终态写入幂等，取消会中断执行线程 |
| `domain/tool/terminal/TerminalTools` | 同名 | simplified | 第 11 站：open/send/read/close/list 五个工具同步执行（本仓库 `ToolDefinition.execute(Map)`）；`Open` 额外接收会话 cwd 作为工作目录边界 |
| `domain/tool/jobs/Job*Tool` | 同名 | simplified | 第 11 站：job_run（异步启动并限制输出 60000 字符）、job_list、job_output（回填最多 20000 字符）、job_kill；job_run 的 cwd 限制在会话 cwd 内 |
| `domain/tool/shell/LocalShellRunner` | 同名 | simplified | 第 11 站改进：输出由独立线程读取，超时/中断时强杀进程树（子进程一并销毁），保证 Job 取消真正杀掉进程 |
| `domain/agent/service/AgentRunRegistry` + `domain/tool/service/AgentToolCatalog` | 同名 | simplified | 第 11 站：按会话装配 terminal_*/job_* 工具；取消 Agent 时关闭该会话打开的终端并终止仍在运行的后台任务 |

## 5. api 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `api/stream/IAgentStreamApi` | 同名 | same | 契约：`SseEmitter sendMessageStreaming(request)`；trigger 依赖接口，实现留在 `trigger.service.stream` |
| `api/dto/PendingApprovalDTO` | `PendingApprovalResponseDTO` | simplified | 第 06 站：待办视图（审批 id/session/工具/摘要/参数/时间） |
| `api/dto/SaveModelSettingRequestDTO` / `ActivateModelSettingRequestDTO` / `DeleteModelSettingRequestDTO` / `ModelSettingResponseDTO` / `ChannelPresetResponseDTO` / `DiscoverModelsRequestDTO` | 同名 | same | 第 10 站：模型设置与渠道模板的协议 DTO |
| `api/dto/CreateWorkspaceRequestDTO` / `RenameWorkspaceRequestDTO` / `ReorderWorkspaceRequestDTO` / `WorkspaceEntryResponseDTO` | 同名 | simplified | 第 11 站：`CreateWorkspaceRequestDTO` 增加可选的 `path` 字段（支持把已存在目录注册为工作区）；其余字段一致 |
| `api/dto/Terminal*RequestDTO` / `Terminal*ResponseDTO` | 同名 | same | 第 11 站：终端 DTO；`TerminalSendRequestDTO.command` 用 `@JsonAlias("input")` 兼容课程验收 curl 的 input 字段 |

## 6. case 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `cases/agent/AgentUseCase` | 同名 | simplified | 第 05 站起退化为薄壳：校验 → 选管线 → `execute`；原版委托 `AgentMessageFactory` 策略树，本站现在也这样做了 |
| `cases/agent/AgentUseCase#sendMessageStreaming` | 同名 | same | 第 03 站定签名（request + `deltaSink` / `reasoningSink` / `toolCallSink` / `finishSink`）；第 05 站起内部改为走流式管线，节点代码与阻塞形态完全共用 |
| `cases/agent/AgentMessageFactory` | 同名 | simplified | 第 05 站：接线点（Resolve→Intent→Dispatch→Collect），阻塞/流式共用节点，差别只在 sink 有没有实体 |
| `cases/agent/AgentResolveNode` | 同名 | simplified | 第 05 站：取/建实例、cwd 变更重建工具、RUNNING 提前拒绝。原版还负责从事件日志恢复实例 |
| `cases/agent/AgentIntentNode` | 同名 | extended | 第 05 站基础上：冲突或依赖历史时走无工具模型分类，失败降级 CLARIFICATION；阻塞和流式共用 |
| `cases/agent/ModelIntentClassifier` | 原工程无对应类 | deviation | 本轮新增模型分类协作类，复用 LLM 端口和模板；原工程仅规则分类，后续阶段评估对齐 |
| `cases/agent/AgentDispatchNode` | 同名 | simplified | 第 05 站：抢实例 → 写账本 → 重建历史 → 装配提示词 → 跑 ReAct；finally 放开实例。原版是投递 Inbox + kick 异步驱动 |
| `cases/agent/AgentCollectNode` | 同名 | simplified | 第 05 站：只投影本轮、ToolCall/ToolResult 按 callId 配对、增量落库。原版用 `whenIdle().join()` 等异步回合结束 |
| `cases/orchestration/StrategyHandler` + `AbstractStrategyRouter` | 同名 | same | 第 05 站：节点契约（null 继续 / 非 null 终止）+ `isEnd()`；基类把「下一个」固定成字段 |
| `cases/orchestration/CasePipeline` | 同名 | simplified | 第 05 站：`of(name, root, contextFactory)` + `execute`；推进/日志/异常收敛/关闭上下文/32 步防环 |
| `cases/orchestration/AgentMessageContext` | `AgentMessageDynamicContext` | simplified | 第 05 站：只留 agent/intent/template/turnResult + 四条 sink；原版的 approvalMode、sandboxRoots、attachSinks 留到 06 站 |
| `cases/agent/AgentResolveNode` | 同名 | simplified | 第 07 站：内存无实例时按 agentId 查会话头并回放事件恢复；cwd 变更同步会话头 |
| `cases/agent/AgentDispatchNode` | 同名 | simplified | 第 07 站：执行前按阈值压缩历史（摘要事件写在本轮 userMessage 之前）；摘要失败跳过 |
| `cases/task/HarnessTaskUseCase` | `SubmitHarnessTaskCaseImpl` + `ApprovalCommandCaseImpl` + 策略树工厂 | simplified | 第 08 站：DTO ↔ 领域命令/结果翻译的薄壳 |
| `cases/task/AgentTaskExecutionPort` | `execution/adapter/port/IModelExecutionPort` 实现 | simplified | 第 08 站：复用 Agent 链路执行任务 prompt；agentId = sessionId |
| `cases/config/LlmRequestTemplateProvider` | 原版散在 AgentUseCase | simplified | 第 05 站抽出：渠道配置 → 请求模板，让节点保持零 Spring 注解；第 10 站改为经 `AgentModelSettingResolver` 解析渠道后产出带 provider/model/baseUrl/apiKey/protocol 的模板 |
| `cases/config/AgentServiceConfig` | 原版在 domain 里用 `@Service` | simplified | 第 05 站：领域服务（Registry/Classifier/Assembler/History）保持零注解，在这里 `@Bean` 装配。第 06 站给 Registry 注入审批矩阵/Broker/Hook/沙箱模式；第 10 站装配 `ChannelPresetQueryService` / `ModelSettingService` / `AgentModelSettingResolver` |
| `cases/runtime/ModelSettingUseCase` | `ChannelPresetQueryCaseImpl` + `ModelSettingQueryCaseImpl` + `ModelSettingCommandCaseImpl` + 节点策略树 | simplified | 第 10 站：DTO ↔ 领域 VO 翻译与入口校验的薄壳，不建单节点流水线 |

## 7. infrastructure 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `infrastructure/config/HarnessApplicationConfig` | 同名 | simplified | 第 02 站：只装配 `deepSeekAdapter` + `llmRuntimePort`（把容器内所有 `LlmAdapter` Bean 按 `providerId` 注册进内存路由）；第 06 站加 `PermissionMatrix` / `RuntimeApprovalBroker` / `HookService` 三个 Bean；第 10 站注册全部内置模板的协议路由适配器并设置 `fallbackFactory`，任意新 provider 无需新 Bean |
| `infrastructure/config/ApprovalSettings` + `SandboxSettings` | 原版散在 `@Value` 与 Port 里 | simplified | 第 06 站：`@ConfigurationProperties` 绑定 `harness.approval.*` / `harness.sandbox.*`；列表配置不用 `@Value` |
| `infrastructure/dao/IHarnessModelSettingDao` + `dao/po/HarnessModelSettingPO` + `adapter/repository/ModelSettingRepository` | 同名 | same | 第 10 站：MyBatis 注解 DAO（upsert + 按 active 查询 + 清空/激活/删除）；仓储用 `@Transactional` 保证「先清后置」原子；`save` active 记录时同样先清空所有 active |
| `infrastructure/dao/SessionEventMapper` / `SessionHeaderMapper` + `SessionEventRow` / `SessionHeaderRow` | `infrastructure/dao/*`（IHarnessSessionDao / ISessionEventDao / PO / Repository 多层） | simplified | 第 07 站：两个 MyBatis 注解 Mapper + record 行对象；砍掉 PO/Repository 转发层 |
| `infrastructure/adapter/eventstore/JdbcSessionEventStore` | `JdbcSessionEventStore` | simplified | 第 07 站：整条事件 JSON 落 payload_json；循环单条 insert；无显式事务 |
| `infrastructure/dao/TaskRepositoryMapper` + `TaskRow` / `TaskSessionRow` / `TaskViewRow` | `infrastructure/dao/*Task*` | simplified | 第 08 站：任务/会话写入 + CAS 条件 UPDATE + JOIN 按状态查询 |
| `infrastructure/adapter/task/JdbcTaskRepository` | 原版任务/会话两个 Repository | simplified | 第 08 站：两处小事务（save / transition），status 以 harness_session 为准 |
| `infrastructure/adapter/llm/LlmAdapterFactory` + `ProtocolRoutingAdapter` | 同名 | same | 第 10 站：openai/ollama → `OpenAiCompatibleAdapter`，anthropic → `AnthropicAdapter`；委托适配器按请求携带的 protocol 动态选择，并补齐缺省 baseUrl/apiKey/protocol |
| `infrastructure/adapter/llm/UpstreamModelSyncService` | 同名 | same | 第 10 站：openai/anthropic 走 `GET {base}/models`，ollama 走 `GET {base}/api/tags`（兼容误填 /v1）；失败抛错由调用方提示，不覆盖已有配置 |
| `infrastructure/adapter/llm/InMemoryLlmRuntimePort`（重试部分） | 同名 | simplified | 第 10 站前已有 retry + fallbackFactory 骨架；第 10 站补测试覆盖：未转发任何 chunk 时可重试并发出 `StreamChunk.Retry`，预算耗尽标注重试次数，已转发内容不重试，未注册 provider 经 fallbackFactory 动态创建 |
| `infrastructure/adapter/terminal/LocalTerminalPort` | 同名 | simplified | 第 11 站：常驻 shell + 输出缓冲区（上限 60000 字符）+ 命令完成标记（内部 marker 用完即从缓冲区移除）实现 send 等待与 read 尾部读取；非 PTY（无作业控制/彩色提示符） |
| `infrastructure/adapter/jobs/InMemoryJobRegistryRepository` | 同名 | same | 第 11 站：内存 Map 存储任务记录，重启即丢 |

## 8. trigger 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `trigger/http/AgentController` | 同名 | simplified | `POST /message`（`Response<DTO>`）+ `POST /stream`（`SseEmitter`，`produces=text/event-stream`）；原版经 `IAgentApi` / `IAgentStreamApi` 两层门面，本仓库用例直调、流式走同名 `IAgentStreamApi` 接口 |
| `trigger/service/stream/AgentStreamApi` | 同名 | simplified | 第 03 站：实现同名 `IAgentStreamApi`；`SseEmitter(0)` + 15s `:keepalive` + 60ms `DeltaBatch` 合批；帧名 `meta` / `chunk` / `reasoning` / `finish` / `done` / `error` 与原版一致；原版经 `IAgentApi` 门面调用例，本仓库直接调 `AgentUseCase`；`done` 暂未做“当前回合裁剪”（原版 `DonePayloads`，见差异笔记） |
| `trigger/service/stream/DeltaBatch` | 同名 | same | 60ms 时间窗合批，锁内发送保证分片顺序；无后台线程，收尾由调用方 `flush()` |
| `trigger/http/RuntimeApprovalController` | `trigger/http/command/RuntimeApprovalController` + `HarnessApproval*` 两套 | simplified | 第 06 站：`GET /api/harness/approvals/pending` + `POST /api/harness/approvals/{idOrSessionId}/resolve`；path 参数兼容审批 id 与会话 id，body 兼容 `verdict`/`decision` 与连字符写法；砍掉提交期审批的 Controller/Service/API 门面 |
| `trigger/http/HarnessConsoleController` | `HarnessConsoleQueryController` | simplified | 第 07 站：`GET /api/harness/console/sessions`、`.../{id}/messages`、`.../{id}/events?afterSeq=`；只读、无鉴权与分页 |
| `trigger/http/HarnessTaskController` | 同名 | simplified | 第 08 站：`POST /api/harness/tasks/submit` + `GET /api/harness/tasks/pending`（待审批列表放这里，因 `/api/harness/approvals/pending` 已是运行期审批） |
| `trigger/http/TaskApprovalController` | `HarnessApprovalCommandController` | simplified | 第 08 站：`POST /api/harness/approvals/{sessionId}/approve` |
| `trigger/http/HarnessModelSettingController` | `HarnessModelSettingQueryController` + `HarnessModelSettingCommandController` + `HarnessModelDiscoveryController` | simplified | 第 10 站：合并为 `/api/harness/settings/models` 的 GET/POST、`/active`、`/{channelCode}` DELETE、`/discover`；砍掉 API 门面转发层；发现接口直调 `UpstreamModelSyncService` |
| `trigger/http/HarnessChannelPresetController` | `HarnessChannelPresetController` | simplified | 第 10 站：`GET /api/harness/channels/presets`；经 `ModelSettingUseCase` 调模板查询服务 |
| `trigger/service/workspace/WorkspaceRegistryService` | 同名 | simplified | 第 11 站：工作区 CRUD/排序/目录浏览 + `validateCwd` 越界校验（规范化 + `toRealPath` 防符号链接逃逸）；额外把用户指定路径的工作区持久化到 root 下的 `.workspaces.tsv` |
| `trigger/http/WorkspaceQueryController` + `WorkspaceCommandController` | 同名 | simplified | 第 11 站：`GET/POST/PATCH/DELETE /api/agent/workspaces*`、`PUT /api/agent/workspaces/order`、`GET /api/agent/workspaces/list`；砍掉 API 门面层 |
| `trigger/http/TerminalCommandController` + `TerminalQueryController` | 同名 | simplified | 第 11 站：`/api/harness/terminal/sessions` 打开/列表、`/{id}/send`、`/{id}/read`、`/{id}/close`；open 时用 `WorkspaceRegistryService.validateCwd` 拒绝工作区外的 cwd |
| `trigger/http/HarnessJobController` | 原版无独立 Job REST 控制器 | deviation | 第 11 站新增：`GET /api/harness/jobs`、`GET /api/harness/jobs/{id}`、`POST /api/harness/jobs/{id}/kill`，供控制台面板展示/终止后台任务 |
| （其余待后续站逐个登记） | | | |

## 9. app 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `app/.../app/Application.java` | 同名 | same | 从 0 手写（G1.1）：全包扫描 + @MapperScan |
| `app/.../app/StartupInfoRunner.java` | 同名 | simplified | ApplicationRunner 打印端口/profile/脱敏数据源（G1.3 教练代笔，teach-back 通过） |
| `app/.../resources/static/index.html` + `app.js` + `app.css` | 同名 | simplified | 第 09 站：对话/审批/任务/会话四个功能区；旧 `sse.html`/`debug.html` 保留；第 10 站新增「模型」面板（渠道列表/模板填充/保存/激活/删除/发现模型） |；第 11 站新增「工作区」与「终端」面板（工作区增删/排序/填入终端 cwd，终端打开/发送/读取/关闭 + 后台 Job 列表/看输出/终止） |

---

## 10. Deviations（既定偏差）

| 本仓库 | 原项目 | 为什么 | 计划 |
| --- | --- | --- | --- |
| 父 POM 坐标 `deepseek-harness-java-zero` | `deepseek-harness-java` | 避免与原工程/个人版在 IDE、本地仓库混淆 | 永久保留 |
| 版本 `0.1.0` | `0.1.7` | 独立版本线，从零开始计 | 永久保留 |
| 无 `plugins/sample-tools-plugin`、`plugins/deepseek-harness-plugin-archetype` 模块 | 有 | 第 13 站（Java 插件 SPI）内容，提前建空模块无意义 | 第 13 站补 |
| types POM 无 SCM/licenses/developers/发布插件注释 | 有 | 原作者的中央仓库发布管道，与架构无关 | 永久省略 |
| app POM 无 sample-tools-plugin 依赖及 JAR 拷贝执行 | 有 | 同 plugins 模块，第 13 站内容 | 第 13 站补 |
| 控制台为原生 JS 单页（无构建链、无 CDN） | 原版为完整控制台（207KB app.js + 本地化 marked/DOMPurify 等） | 第 09 站只做测试台基线，Markdown 渲染与安全库留到第 15 站 | 第 15 站补 |
| 审批 REST 两个端点 | 提交期审批 + 运行期审批各一套 API/Controller/Service | 本站只有运行期审批（工具执行前挂起）；提交期审批要等第 08 站有任务对象才有意义 | 第 08 站已补：`/tasks/submit`、`/tasks/pending`、`/approvals/{sessionId}/approve` |
| 提交期审批不按执行画像强制（ignored `harness.approval.required-profiles: [web]`） | 原版 web 画像一律待审批 | 与第 08 站验收「web + 无工具 = 直接 COMPLETED」矛盾；本站按「启用工具是否命中权限矩阵」判定 | 需要时可在 `TaskSubmissionService.needsApproval` 加一行画像判断 |
| 任务生命周期事件不写 `harness_session_event_log` | 原版写 task/submitted 等事件 | 与 Agent 对话事件共享 `(session_id, seq)` 唯一键，要先解决 seq 归属 | 状态以 `harness_session.status` 为准，第 12 站做工作流时再统一 |
| 模型设置不建 API 门面接口（`IHarnessModelSetting*Api`）与单节点 Pipeline | 原版 Controller → Api 门面 → CaseImpl → 策略树节点 | 第 10 站沿用本站 06–09 站的简化风格：Controller → UseCase → 领域服务直连；行为与路径一致 | 需要多入口（gRPC/CLI）时再抽门面 |
| `AgentModelSettingResolver` 兜底渠道取 `harness.llm.deepseek.default-provider` | 原版取 `default-channel`（默认 default），兜底 provider 固定 custom | 本仓库 `harness.yml` 现有 key 是 `default-provider`，且已验证 provider 路由可从该值取得；兜底时 channel/provider 同取该值 | 保留现有配置 key，避免破坏前序站 |
| `AgentOptions` 不含 `ApprovalModeVO` | 含 | 本仓库审批模式由请求 `approvalMode` 单独处理，不进模型渠道解析结果 | 保持 |
| 工作区创建支持可选 `path` | 原版 `CreateWorkspaceRequestDTO` 只有 `name`（固定在 workspace root 下建目录） | 课程验收示例会传 `{"name":"learn-10","path":"/tmp/learn-10"}`；额外路径工作区持久化到 `.workspaces.tsv` | 保留 |
| 终端工具 cwd 边界取会话 cwd | 原版工具只传 `ITerminalPort`，没有额外边界参数 | 领域工具无法依赖 trigger 层的工作区注册表；用会话 cwd 作为终端/Job 工作目录边界，HTTP 入口则用 `WorkspaceRegistryService.validateCwd` 对齐工作区 | 保留 |
| `TerminalSendRequestDTO` 接受 `input` 别名 | 原版字段 `command` | 兼容课程验收 curl 的 `{"input":"pwd\n"}` 写法 | 保留 |
| 终端读取只返回尾部片段，未做增量游标 | 原版同样只返回尾部 maxChars | 课程常见坑提到的增量游标未做；当前从缓冲区尾部按 maxChars 截取 | 需要时在 `TerminalReadResultVO` 加游标 |

---

## 11. 从 0 写的差异笔记

> 每站 diff 之后，把“我的写法 vs 原版写法”值得记住的差异记在这里（数据结构选择、并发处理、边界条件等）。

| 站 | 类 | 我的写法 | 原版写法 | 学到什么 |
| --- | --- | --- | --- | --- |
| 02 | `infrastructure/.../InMemoryLlmRuntimePort` | 路由失败用 `singleChunkStream`，调用方订阅时才投递 `Finish(Error)` | 先 `SubmissionPublisher.submit` + `close`，再把 Publisher 返回 | `SubmissionPublisher` 不为订阅前提交的元素保留缓冲，同步产生的终态 chunk 会被静默丢掉；异常编码进值对象后还必须保证投递时机 |
| 03 | `case/.../AgentUseCase` | `sendMessage` 委托 `sendMessageStreaming`，一次性对话传空 sink | 原版用 `pipeline()` / `streamingPipeline(...)` 两个入口，共享策略树 | 本仓库还没有策略树，共用一条收流方法可避免“阻塞版/流式版”的事件记录逻辑各自漂移；空 sink 无额外开销 |
| 03 | `trigger/.../AgentStreamApi#sendDone` | `done` 直接带本回合全部 `messages` + `messageCount` + `totalChunks` | 原版 `DonePayloads` 只取当前回合消息，完整历史另有查询接口兜底 | 本仓库 `sessionId` 每请求新建，`messages` 天然只有本轮；第 04/05 站会话复用后必须补“当前回合裁剪”，否则长对话 `done` 会随轮次线性膨胀 |
| 03 | `case/.../AgentUseCase` chunk kind | 初版用 `text` / `reasoning`，已对齐为 `text-delta` / `reasoning-delta` | 原版 `text-delta` / `reasoning-delta` | payload 语义要对齐，否则第 04/14 站消费方还得再做一层映射 |
| 03 | `SurfaceProjector` / `SurfaceEventType` | 初版把 chunk 当 surface 事件并逐片 Append；修正后只投影 USER_MESSAGE / ASSISTANT_MESSAGE，chunk 走 SSE | 原版同样把 chunk 排除在 surface 之外 | chunk 是实时通道素材，不是回放渲染真相；混在一起会把 reasoning 追加进助手气泡 |
| 06 | 沙箱判定 | 放在 `ShellExecuteTool` / `FsWriteTool` 内部（`SandboxPolicy` 注入） | 原版是 `SandboxedShellExecutor` / `SandboxedFsService` 包装本地实现 | 工具是动作发起者，判定放这里少一层跳转；代价是每个工具自己记得调用，漏一个就是洞——所以策略对象必须随工具一起构造，不能事后 set |
| 06 | 审批阻塞点 | `gate.check()` 在派发线程上同步阻塞，工具执行才进超时线程池 | 原版在 `ToolCallExecutor.checkApproval` 里同步调用 gate，结构一致 | 审批等待不能算进工具超时，否则「等人 10 分钟」会被 120s 工具超时打断 |
| 06 | Hook 方言 | 只支持 Java 函数注册 | 原版支持 Claude Code / DSH 两套 JSON 协议方言与命令行 Hook | 我们还没有外部脚本生态；等第 13 站插件 SPI 起来后，在 `HookHandler` 上包一层协议适配即可，接口不用改 |
| 07 | 落库时机 | 轮末由 Collect 节点批量落增量（`persistedSeq` 记进度） | 原版 `PersistingSessionLog` 覆写 append 逐条同步落库 | 逐 chunk 同步落库等于每条 SSE 增量一次 insert；批量写代价小得多。代价是进程在轮中途崩溃会丢掉这一轮（事件未落库），需要时可在 step 边界加 flush |
| 08 | 状态流转 | 单句 `UPDATE ... WHERE status = from` CAS + 小事务，模型调用在事务外 | 原版状态机完整但事务边界靠调用方约定 | 把「状态机约束 + 并发唯一推进 + 幂等基础」压进一条 SQL；`HarnessStatus.canTransitionTo` 只做可读规则与单测断言 |
| 08 | 任务执行 | `AgentTaskExecutionPort` 复用完整 Agent 链路（agentId = sessionId） | 原版 `HarnessExecutionService` 直接调模型端口，不走 ReAct | 复用 ReAct/工具/落库，任务对话可直接用第 07 站控制台查询 |
| 10 | 渠道切换 | 解析在 `AgentModelSettingResolver`（规则 + 现状查询），模板拼装留在 `LlmRequestTemplateProvider`，运行时由 `ProtocolRoutingAdapter` 读请求里的 protocol 选适配器 | 原版在 AgentResolveNode 里构建 AgentOptions，再经 adapter 层协议路由 | 把「选哪个渠道」与「渠道怎么连」拆开：渠道选择零 Spring、可单测；协议选择留在基础设施并靠 fallbackFactory 承接任意新 provider，新增渠道不需要改配置类 |
| 11 | 后台任务取消与进程清理 | `JobRegistryService.cancel` 先写 KILLED 终态并 `Future.cancel(true)`，由 `JobRecord.complete` 的幂等守卫防止工作线程覆盖终态；`LocalShellRunner` 中断时强杀进程树 | 原版 cancel 仅写记录（进程可能仍在跑） | 取消要真正落到进程：只改状态不杀进程，会留下孤儿进程和占满的输出缓冲 |

---

## 12. 第 12–15 站登记（补充）

### domain 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `domain/goal/*` + `infrastructure/adapter/repository/GoalRepository` + `GoalStateMapper` | 同名 | simplified | 第 12 站：目标状态机（CREATE/UPDATE/PAUSE/RESUME/COMPLETE/BLOCK/CLEAR）与 `harness_goal_state` 持久化；GoalTools 三件套注册进会话工具目录 |
| `domain/plan/*` + SessionEvent `PlanModeChange` | 同名 | simplified | 第 12 站：`PlanModeState` sealed + `PlanModeService`（事件折叠）+ `ExitPlanModeTool`；计划模式提示词由 `AgentDispatchNode` 注入 |
| `domain/todo/*` + SessionEvent `TodoWrite` / `TodoWritePayload` | 同名 | simplified | 第 12 站：完整列表覆盖写入，重复/in_progress 校验，事件投影见 `TodoQueryController` |
| `domain/workflow/*` + `infrastructure/adapter/workflow/LocalWorkflowEnginePort` | 同名 | simplified | 第 12 站：本地实现把 script/prompt 交给单 Agent 的 `ReactLoopAgent` 执行，只推终态 SSE 事件；原版是 Node 脚本 DAG 编排 |
| `domain/schedule/*` + `InMemoryScheduleRepository` + `ScheduleTools` | 同名 | simplified | 第 12 站：内存仓储、无驱动方（`drive()` 需手动调用），重启即丢——课程要求的已知边界 |
| `domain/plugin/*` + `IPluginRuntimePort` | 同名 | simplified | 第 13 站：插件安装态与生命周期服务；插件安装记录为内存 Map（原版落 `harness_plugin_installation` 等表） |
| `domain/tool/mcp/*` + `domain/skill/*` + `domain/tool/subagent/*` | 同名 | simplified | 第 14 站：`IMcpClient`/`McpServerConfig`/`McpToolAdapter`/`McpBootstrap`；技能发现端口与 `SkillTool`；`SubagentRegistry`/进程内 Spawn/Fork/外部 CLI provider/`SubagentTool` |
| `domain/tool/service/AgentToolCatalog` / `SessionToolServices` | 同名 | simplified | 第 11–14 站：按会话装配终端/Job/Goal/Plan/Todo/Schedule/Skill 工具，共享注册表挂插件/MCP/Subagent/扩展工具 |
| `domain/agent/service/AgentRunRegistry.cancel` | 同名 | simplified | 第 15 站：取消会中断执行线程并回收该会话终端与后台 Job |

### infrastructure / trigger / app 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `infrastructure/adapter/plugin/java/*` | 同名 | simplified | 第 13 站：`JavaPluginLoader`（URLClassLoader + plugin.yaml + ServiceLoader 回退）、`SpringPluginContext`（注册/逆序回收）、`InMemoryPluginConfigStore`（原版有 DatabasePluginConfigStore）、`InProcessPluginEventBus`、`JavaPluginRuntimeManager`、`PluginHotReloader` |
| `infrastructure/adapter/plugin/JsonRpcPluginToolBridge` + `NodeBridgeRuntimeManager` + `CompositePluginRuntimePort` | 同名 | simplified | 第 14 站：Node sidecar 换行 JSON-RPC 2.0（initialize/tools/list/tools/call），入口限定插件目录内 .js/.mjs/.cjs；运行时按 JAVA_NATIVE / DSH_NODE_BRIDGE 路由 |
| `infrastructure/adapter/mcp/StdioMcpClient` + `HttpMcpClient` + `McpRuntime` | 同名 | simplified | 第 14 站：stdio 换行 JSON-RPC 完整流程；HTTP 客户端用 POST JSON-RPC（兼容 JSON/SSE 响应体），未做长连接 SSE 会话恢复 |
| `infrastructure/adapter/skill/FilesystemSkillProviderPort` | 同名 | simplified | 第 14 站：扫描 `<root>/<name>/SKILL.md` 与 `<name>.md`，支持 front matter 的 name/description；相对 root 先按 cwd 再按进程目录解析 |
| `infrastructure/adapter/extension/ExtensionManagementService` + `ExtensionAgentToolRegistrar` | `ExtensionManagementService` + 原版工具注册器 | simplified | 第 14 站：MCP 配置/启停、技能安装/删除、inventory、`extension_*` 六个工具；配置文件 `~/.dsh/extensions.json`（可用 `harness.extensions.file` 覆盖）；原版工具注册器在 domain，这里放在 infra 适配层 |
| `trigger/http/HarnessPluginController` / `HarnessExtensionController` / `Goal*Controller` / `PlanModeController` / `TodoQueryController` / `WorkflowController` / `ScheduleController` | 各同名或合并控制器 | simplified | 第 12–14 站：对应 REST 接口；砍掉 API 门面层 |
| `trigger/filter/ApiKeyAuthInterceptor` + `WebMvcConfig` | 同名 | same | 第 15 站：只拦 `/api/**`，`X-API-Key` 或 `Authorization: Bearer`；`harness.auth.api-keys` 为空放行；静态资源与 `/actuator` 放行 |
| `trigger/http/EffectiveConfigController` + `AgentCancelController` | 原版无同名 | deviation | 第 15 站：脱敏生效配置查询、停止按钮取消接口 |
| `app/.../application-standalone.yml` + `Dockerfile` + `docker-compose.yml` + `scripts/package-local.sh` | 同名/类似 | simplified | 第 15 站：H2 standalone profile（schema.sql 兼容）、MySQL compose、本地 zip 分发包 |
| `app/.../static/vendor/{marked,purify,highlight}.min.js` + `app.js` | 同名本地化资源 | simplified | 第 15 站：Markdown 渲染 `marked.parse → DOMPurify.sanitize → hljs`，本地文件无 CDN；停止按钮、SSE 45s 空闲看门狗与取消接口 |
| `app/.../StartupInfoRunner` | 同名 | simplified | 第 15 站：启动日志追加模型（provider/model）与插件数量，数据源凭据脱敏 |
| `docs/production-notes.md` | 原版运维文档 | deviation | 第 15 站：认证/部署/可观测性/单实例内存边界说明 |

### 第 12–15 站关键偏差

| 本仓库 | 原项目 | 为什么 | 计划 |
| --- | --- | --- | --- |
| Goal/Todo/PlanSchedule 相关 API 合并为少量控制器；Plan 模式入口用 `/api/harness/plan/*` 而非请求参数 | 原版事件/请求字段更完整 | 课程要求通过 API/控制台验收；避免改动已稳定的 `AgentMessageRequestDTO` 字段 | 保留 |
| Workflow 本地实现基于提示词单 Agent，只推终态 SSE 事件 | 原版基于 Node 脚本与多阶段 DAG | 课程常见坑已说明「目前只推终态事件」；先保证启动/流式/取消接口与运行句柄 | 保留 |
| 插件安装记录与扩展 MCP 配置为内存/文件存储 | 原版插件三张表 + 数据库配置 | 单机练习阶段优先跑通生命周期与运行时隔离；配置用 `~/.dsh/extensions.json` 持久化 MCP | 多实例前需换持久化 |
| Subagent 外部 CLI provider 仅做命令存在性检查 + 进程执行/超时/截断 | 原版 ACP/Codex 有协议握手 | 课程最小实现允许先用进程内 Spawn，外部 CLI 作为可选能力 | 需要时补协议适配 |
| 控制台 Markdown 用本地 vendor 文件，未引入构建链 | 原版有完整前端工程与本地化库 | 单页原生 JS 仍保持无构建链，仅新增三个本地脚本与 CSS | 保留 |
| 停止按钮 = 前端 abort + 取消接口 + 中断执行线程 | 原版有更完整的协同取消令牌 | 当前循环同步执行，线程中断可打断模型等待；工具内部不支持协作取消的会跑完 | 后续可加取消令牌 |

---

## 13. 第 16 站登记（数字人·协作·A2A，可选站）

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `infrastructure/digitalhuman/DigitalHumanService` + `DigitalHumanEntity` + `dao/po/DigitalHumanEndpointPO` + `digitalhuman/IDigitalHumanEndpointDao`/`InMemoryDigitalHumanEndpointDao` | 同名（原版 DAO 在 `infrastructure/dao` + JDBC） | simplified | 第 16 站：数字人身份 + 端点管理、discover 探测 AgentCard、health-check；身份与端点为内存存储（重启即丢）；`IDigitalHumanEndpointDao` 放在 `digitalhuman` 包避免被 MyBatis `@MapperScan` 误扫；token 不落库，仅内存凭据表引用 |
| `infrastructure/digitalhuman/RemoteEndpointCredentialRegistry` | 同名 | same | 第 16 站：远端端点 token 内存引用表，不写日志/不回显 |
| `infrastructure/digitalhuman/CollaborationService` | 同名 | simplified | 第 16 站：房间/参与者/任务/产物/房间事件（seq 单调递增），房间消息指派给数字人并复用 `ReactLoopAgent` 后台执行，输出落文本产物与 assistant/artifact/task 事件；内存存储，未做多轮 DAG 编排与 SSE 房间事件流 |
| `infrastructure/digitalhuman/AggregatingRuntimeApprovalGateway` | 同名 | simplified | 第 16 站：本地 `RuntimeApprovalBroker` + 远端数字人端点 `GET /api/harness/approvals/pending` 聚合与裁决转发；控制器改为经它查询/裁决；无远端端点时等价本地 Broker |
| `trigger/http/DigitalHumanController` / `CollaborationController` | 同名 | simplified | 第 16 站：同时映射 `/api/digital-humans`、`/api/harness/digital-humans` 与 `/api/collaboration`、`/api/harness/collaboration`；砍掉 API 门面层；未做房间参与者权限鉴权与 SSE stream |
| `trigger/http/AgentCardController` | 同名 | simplified | 第 16 站：`/.well-known/agent-card.json`、`/.well-known/agent.json`、`/.well-known/dsh-agent-card`；配置 key 用 `harness.agent-card.*` |
| `trigger/http/A2AController` | 同名 | simplified | 第 16 站：`/a2a` JSON-RPC（message/send、message/stream SSE、tasks/get、tasks/cancel）；内部直接调 `AgentUseCase`（agentId=contextId）；未实现 A2A 全部任务恢复/推送通知细节 |
| `trigger/http/RuntimeApprovalController` | 同名 | simplified | 第 16 站：改为经 `AggregatingRuntimeApprovalGateway` 聚合本地与远端待审批 |
| `app/.../static/index.html` + `app.js` | 控制台 | simplified | 第 16 站：新增「协作」面板（数字人创建/列表、房间创建/选择、加入参与者、发消息、任务/产物/事件回放、AgentCard 查看）；既有审批面板自动显示聚合后的远端待审批 |

### 第 16 站偏差说明

- 数字人、协作房间、房间事件均为**内存存储**（schema 中对应表未启用）；单实例可用，重启即丢。
- 房间消息是手动模式指派：未做原版的 LLM 自动拆解多任务 planner、任务续跑/重试/改派，以及房间 SSE 推送。
- A2A 实现覆盖 message/send、message/stream、tasks/get、tasks/cancel，任务态存内存；未覆盖 push notification 与跨实例任务恢复。
- 房间成员鉴权简化为「只能指派房间内参与者」；远端凭据放内存注册表，不写配置明文。
