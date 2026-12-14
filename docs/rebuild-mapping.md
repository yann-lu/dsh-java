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
| 7 个模块 POM | 同名 | copied | 依赖方向一致；去掉了 types 的 SCM/发布元数据和 app 的 sample-tools-plugin（第 12 站补） |
| 全部包目录树 | 同名 | copied | 425 个目录 1:1 铺好，空目录为架构地图 |
| `app/.../resources/application.yml` 等配置 | 同名 | copied | 环境管道；api-key 走环境变量占位符 |
| `app/.../resources/schema.sql` | 同名 | copied+ | DDL 整体拷入，**增补了全部列级 COMMENT 备注**（原版只有表级 `--` 注释）；表结构/索引/种子与原版一致 |
| `app/.../resources/application.yml` | 同名 | copied+ | 环境管道；数据源改为本机 MySQL（localhost:3306），删除注释残留的示例密码 |
| `app/.../resources/static/` | 同名 | missing（14） | 控制台页面属实现，第 14 站自己写 |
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

## 5. api 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `api/stream/IAgentStreamApi` | 同名 | same | 契约：`SseEmitter sendMessageStreaming(request)`；trigger 依赖接口，实现留在 `trigger.service.stream` |

## 6. case 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `cases/agent/AgentUseCase` | 同名 | simplified | 第 02 站薄用例：阻塞收流 + `BlockAssembler` 组装助手消息后直接返回 DTO；收流后按 `Finish(Error)` 把 `LlmFailure` 还原到 `DTO.error`（否则空块会被误判成“模型未返回任何内容”）；原版委托 `AgentMessageFactory` 策略树 |
| `cases/agent/AgentUseCase#sendMessageStreaming` | 同名 | simplified | 第 03 站：签名与原版一致（request + `deltaSink` / `reasoningSink` / `toolCallSink` / `finishSink`）；增量到达时同时写 `AssistantChunk` 事件并推 sink；`sendMessage` 转为空 sink 的薄委托，两条入口共用同一条收流路径；`toolCallSink` 第 04 站接工具循环时才触发 |
| `cases/agent/IAgentUseCase` | `IAgentUseCase` | temporary | 接口名多了 `r`，属未登记偏差；第 05 站接策略树时决定改名对齐还是保留 |
| （其余待第 05 站起逐个登记） | | | |

## 7. infrastructure 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `infrastructure/config/HarnessApplicationConfig` | 同名 | simplified | 第 02 站：只装配 `deepSeekAdapter` + `llmRuntimePort`（把容器内所有 `LlmAdapter` Bean 按 `providerId` 注册进内存路由）；原版还注册 openai/ollama 适配器、`LlmAdapterFactory`、`ChannelPresets` 渠道路由与 fallbackFactory，留到 09 站 |

## 8. trigger 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `trigger/http/AgentController` | 同名 | simplified | `POST /message`（`Response<DTO>`）+ `POST /stream`（`SseEmitter`，`produces=text/event-stream`）；原版经 `IAgentApi` / `IAgentStreamApi` 两层门面，本仓库用例直调、流式走同名 `IAgentStreamApi` 接口 |
| `trigger/service/stream/AgentStreamApi` | 同名 | simplified | 第 03 站：实现同名 `IAgentStreamApi`；`SseEmitter(0)` + 15s `:keepalive` + 60ms `DeltaBatch` 合批；帧名 `meta` / `chunk` / `reasoning` / `finish` / `done` / `error` 与原版一致；原版经 `IAgentApi` 门面调用例，本仓库直接调 `AgentUseCase`；`done` 暂未做“当前回合裁剪”（原版 `DonePayloads`，见差异笔记） |
| `trigger/service/stream/DeltaBatch` | 同名 | same | 60ms 时间窗合批，锁内发送保证分片顺序；无后台线程，收尾由调用方 `flush()` |
| （其余待第 03 站起逐个登记） | | | |

## 9. app 模块

| 本仓库 | 原项目 | 状态 | 备注 |
| --- | --- | --- | --- |
| `app/.../app/Application.java` | 同名 | same | 从 0 手写（G1.1）：全包扫描 + @MapperScan |
| `app/.../app/StartupInfoRunner.java` | 同名 | simplified | ApplicationRunner 打印端口/profile/脱敏数据源（G1.3 教练代笔，teach-back 通过） |
| `app/.../resources/static/index.html` | 同名 | simplified | 占位页 "dsh-java rebuilding"（G1.4）；原版为完整控制台，第 14 站自己重写 |

---

## 10. Deviations（既定偏差）

| 本仓库 | 原项目 | 为什么 | 计划 |
| --- | --- | --- | --- |
| 父 POM 坐标 `deepseek-harness-java-zero` | `deepseek-harness-java` | 避免与原工程/个人版在 IDE、本地仓库混淆 | 永久保留 |
| 版本 `0.1.0` | `0.1.7` | 独立版本线，从零开始计 | 永久保留 |
| 无 `plugins/sample-tools-plugin`、`plugins/deepseek-harness-plugin-archetype` 模块 | 有 | 第 12 站（Java 插件 SPI）内容，提前建空模块无意义 | 第 12 站补 |
| types POM 无 SCM/licenses/developers/发布插件注释 | 有 | 原作者的中央仓库发布管道，与架构无关 | 永久省略 |
| app POM 无 sample-tools-plugin 依赖及 JAR 拷贝执行 | 有 | 同 plugins 模块，第 12 站内容 | 第 12 站补 |
| `static/` 目录为空 | 有控制台页面 | 控制台是第 14 站实现内容 | 第 14 站自己写 |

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
