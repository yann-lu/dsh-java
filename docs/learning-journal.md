# 学习日志 — 从 0 重建进度存档

> **这是本项目的存档点（checkpoint）文件。**
> 用途：对话上下文丢失（新会话/被压缩）时，AI 先读本文件即可无缝接续；用户说"继续"即表示"读日志、接着教"。
> 维护规则：**每完成一个小目标，AI 负责更新本文件**（勾选状态 + 写下一步）；用户随时可以在"卡点笔记"里补自己的话。
> 配套惯例：**每站关站后写一份复习笔记** `docs/study-notes/stage-0X.md`，结构固定为：**① 这一站的目标（含验收标志）② 技术方案（数据流图+关键决策）③ 核心代码与讲解（真实代码逐段讲，按链路分段；测试类与样板代码不收录，只提验证意图）④ 踩坑速查表 ⑤ 自测题 ⑥ 未竟事项去向表**。stage-02.md 是样例。回顾学习过程看那里。

---

## ⚡ 当前进度（新会话从这里接手）

- **更新时间**：2026-12-14
- **所在阶段**：第 05 站已关站（tag `stage-05`）
- **里程碑**：Agent 有了生命周期——策略树四节点（Resolve/Intent/Dispatch/Collect）跑通，同一 `agentId` 跨轮复用同一 SessionLog 与会话 id，提示词按「身份 + 运行环境 + 意图」装配；全量 57 单测绿。方案 `docs/study-notes/stage-05-design.md`，归档 `docs/study-notes/stage-05.md`
- **给 AI 的接手指令**：第 06 站 approval-hooks-sandbox（`docs/rebuild-roadmap/06-approval-hooks-sandbox.md`）

---

## 学习协议（双方约定）

> **2026-12-09 原则调整（当前生效，覆盖下面各条）**：**教练写代码，用户读懂 + 被追问**。
> - 教练按原版实现重写，但只保留**核心设计理念与架构**：职责边界、接口契约（类名/方法名/事件名/表名对齐原版）、数据与事件的流动方向、失败语义
> - **舍弃设计模式与代码层优化**：策略/工厂/装饰器/SPI/多适配器/泛型抽象/并行调度/缓存等一律不写；能用一个类一个循环讲清楚的就别拆
> - 每交付一小块，按固定顺序讲：**这段在流程里干什么（1-2 句）→ 关键决策为什么这么定 → 比原版砍了什么、砍掉会在哪里出问题**
> - 用户不再动手写；改为读完后回答 2-3 个追问，答不上来就地补讲，不往下推进
>
> **2026-12-01 原则调整（已被上条取代，留作历史）**：学习目标改为**以弄懂整体搭建与原理为主**，不再追求“每个细节代码都亲手写”。
> - ✅ 仍由用户写：承载核心概念/架构决策的代码（如事件契约、WAL、端口），因为写才能真懂
> - ✅ 教练可代写：样板代码、重复性实现、长段 HTTP 解析、DTO 映射等“细节搬运”
> - ❌ 设计模式的流派考据不必深钻；够用即止，重点在“为什么这么搭”

**用户**：
1. 实现代码由教练写；我只负责读懂、能回答“它在流程里起什么作用”，并接受追问验收
2. 卡住超过 ~15 分钟可翻原版实现；看懂即可，不强制关掉重写
3. ❌ 仍禁止整段复制原版实现体充数——由教练改写、讲解，保留契约名但不搬设计模式

**AI（教练）**：
1. **默认由教练写实现**，写成朴素可读的代码；每块附带“它在流程里的位置 + 关键决策 + 砍掉了什么”
2. 每个小目标固定输出四件套：**目标 / 涉及文件 / 关键讲解 / 验收命令**
3. 每完成一个小目标 → 更新本文件 → 布置下一个
4. 原项目路径：`/Users/luyan/workspace/luyan_workspace/deepseek-harness-java`（只读参考）；personal 版同样是"答案"

**配置文件的特殊约定**：`application.yml` / `harness.yml` / `schema.sql` 等已整体拷入（管道性质，不练手写），但每个用到它们的站要完成对应的**对照阅读任务**——能回答"这里面每个 key 为什么存在"。

---

## 站点进度

| 站 | 主题 | 状态 |
| --- | --- | --- |
| 01 | skeleton-and-boot | ✅ 已关站（tag `stage-01`） |
| 02 | domain-model-and-llm | ✅ 已关站（tag `stage-02`，push 待网络恢复后补） |
| 03 | sse-and-session-events | ✅ 已关站（tag `stage-03`） |
| 04 | react-loop-and-tools | ✅ 已关站（tag `stage-04`） |
| 05 | case-pipeline-and-prompts | ⬜ 未开始 |
| 04~15 | （见 roadmap） | ⬜ 未开始 |

---

## 小目标清单

### 第 01 站 · 骨架与启动（POM/包目录/配置已预置，本站只写 Java + 验收）

- [x] **G1.1 启动类** — 写 `Application.java`，standalone profile 能启动 ✅ 2026-11-23（踩坑：IDEA 直跑未激活 profile → 连到原作者库 → 学会读日志：先看最早 WARN，再看 Caused by 底部）
  - 文件：`deepseek-harness-java-app/src/main/java/cn/xiaofuge/deepseek/harness/app/Application.java`
  - 验收：日志出现 `Started Application`，Tomcat 占 8090；能说出 `scanBasePackages` 和 `@MapperScan` 各自为什么这么写
- [x] **G1.2 健康检查 + 建库** — ✅ 2026-11-23（MySQL 路线：localhost:3306，health UP，19 张表建成；schema.sql 补列备注后重建库。4 道口头题转入 G1.3 开场作业）
- [x] **G1.3 启动信息 Runner** — ⚠️ 教练代笔（2026-11-23）+ teach-back 重测 4/5 通过（2026-11-24）。首答 1.5/7 教训：activeProfiles=空数组 ≠ "default" 回退名；Q6/Q7（sql.init、MODE=MySQL）第 07 站抽查
- [x] **G1.4 静态占位页** — ✅ 2026-11-24（**事件**：先拷原版控制台充数→触发硬性禁令→当场撤回，自己重写 101 字节占位页；学到：Spring Boot 内建静态资源映射、git 暂存区 AD/AM 状态含义）
- [x] **G1.5 站点收尾** — ✅ 2026-11-24（依赖树检查、`mvn package` 全绿、jar 启动 health UP + 首页正确；**tag `stage-01` 已打，第 01 站关站**）

---

### 第 02 站 · 领域模型与 LLM（终点：POST /api/agent/message 真调一次大模型）

- [x] **G2.1 types 消息模型** — ✅ 2026-11-24（Message/MessageSource/ContentBlock+4 块，7 个类零 Spring；踩坑：javadoc 撒谎、contents→content、MessageSource 是 sealed 非 enum；ImageBlock 与 Tool 契约类按减法推迟，登记 mapping）。笔记：`docs/study-notes/stage-02.md`
- [x] **G2.2 domain.llm 端口与流式值对象** — ✅ 2026-11-24（8 个契约类含 ResolvedRetryPolicy，零 Spring import；踩坑：`-pl` 单模块编译依赖走 ~/.m2，没 install 过必须带 `-am`）
- [x] **G2.3 BlockAssembler + 单测** — ✅ 2026-11-24（7 测试全绿；亮点：空流不抛异常、把"异常与否"编码进 FinishReason 语义让上层分流——事件溯源风格设计决定；ensure() 乱序防御）
- [x] **G2.4 LLM 适配器** — ⚠️ 有条件通过（2026-11-24）：DeepSeekAdapter 920 行对齐原版规模（+OpenAi/Anthropic/InMemoryPort，2226 行提交 `4b18302`），超出 roadmap 最小实现范围；**欠账：SSE 同包桩测试未交，G2.6 必还**。SubmissionPublisher=生产者消费者桥概念经补课建立
- [x] **G2.5 api/case/trigger 三层薄壳** — ✅ 2026-11-27（**端到端打通**：POST /api/agent/message 真调 DeepSeek 返回 assistant 文本；踩坑：订阅后忘 await 返回空对象→"subscribe 返回≠数据到了"；IAgentUserCase 拼写连错三次；AgentApi 最终依赖契约接口+异常分流；config 用 List<LlmAdapter> 自动收集。遗留：无 key 时 info:"provider" 不可读 → G2.6 修）
- [ ] **G2.6 站点验收** — ①修无 key 可读错误（端口/适配器前置校验，别等 401）②补 G2.4 SSE 桩测试 ③types 零 Spring 复查 ④mapping 登记 + tag `stage-02` + push

---

### 第 03 站 · SSE 流式对话与会话事件日志（终点：curl -N 收到 meta/chunk/finish/done + 事件 seq 可回放）

- [x] **G3.1 事件契约** — ✅ 2026-12-01（用户自写 8 变体+payload 骨架；教练补齐：`isSurfaceEvent()/surfaceIntent()` 接口默认方法、`SurfaceEventType` 判定类、`SessionEventFactory`（seq 填 0 由 SessionLog 统一分配）；编译绿）
- [x] **G3.2 SessionLog + 事件存储端口** — ✅ 2026-12-01（教练代写）：`SessionLog` 内存 WAL（synchronized 分配 seq + appendBatch + restore + 全量快照）；`ISessionEventStore` 端口（append/readAll/readAfter/listHeaders）+ `InMemorySessionEventStore`；坑：Java 17 不支持 switch 模式匹配（21 才有），改 instanceof 链
- [x] **G3.3 事件接入用例 + SurfaceProjector + 链路简化** — ✅ 2026-12-01（事件轨接入 sendMessage：userMessage→turnStart→AssistantChunk×N→assistantMessage→turnEnd→appendBatch；SurfaceProjector 简化版（一个 project 方法+instanceof 链，无策略模式）；**链路大扫除**：删除 IAgentApi/AgentApi/IAgentUseCase/AgentMessageFactory 四个纯转发类，Controller 直接调 AgentUseCase，try/catch 收进 Controller；GenerateOptions 14 参数集中到 buildOptions 并逐行注释；测试同步改构造器注入，9 测试全绿）
- [x] **G3.4 SSE 端到端** — ✅ 2026-12-08（`IAgentStreamApi` 契约 + `AgentStreamApi`（SseEmitter(0)、15s keepalive、60ms DeltaBatch、meta/chunk/reasoning/finish/done/error）+ Controller `/api/agent/stream` + 用例四 sink；curl 验收帧序正确、事件 seq 单调。**review 修正**：kind 对齐 `text-delta`/`reasoning-delta`；chunk 移出 surface（投影只留 UserMessage/AssistantMessage）；补 SessionLog 测试 5 个、流式用例断言 2 个。全量 23 测试绿）
- [x] **G3.5 站点验收** — ✅ 2026-12-09（curl -N 五种帧顺序正确 + 事件 seq 单调 + `docs/study-notes/stage-03.md` 归档 + tag `stage-03`）

---

### 第 04 站 · ReAct 循环与工具系统（终点：模型请求工具 → 执行 → 结果回填 → 继续推理）

- [x] **G4.1 工具契约 + 注册表** — ✅ 2026-12-10（教练代写，4 测试绿）
  - `ToolDefinition`（name / description / parameters / execute）、`ToolExecutionResult`（error + code + content）
  - `ToolRegistry` 端口 + `InMemoryToolRegistry` + `CompositeToolRegistry`（local 覆盖 shared）
  - 简化：同步 execute（原版 `CompletableFuture` + 并行标记）、去掉 `executionMode` / `AbstractTool` / 内容后处理钩子
  - 验收：`mvn -pl deepseek-harness-java-domain -am test -DskipTests=false -Dtest=ToolRegistryTest`
- [x] **G4.2 ToolCallExecutor** — ✅ 2026-12-13（查表/解析/线程+超时执行；四类失败全转结果不抛异常；5 个单测）
- [x] **G4.3 最小工具集** — ✅ 2026-12-13（`FsReadTool` / `FsWriteTool` / `ShellExecuteTool`，工具名对齐原版）
- [x] **G4.4 AgentToolCatalog** — ✅ 2026-12-13（每会话一份 local 注册表 + 可选 shared）
- [x] **G4.5 ReactLoopAgent** — ✅ 2026-12-13（50 步上限；tool_call → 执行 → `role=tool` 回填 → 再请求；4 个单测）
- [x] **G4.6 SSE 工具帧** — ✅ 2026-12-13（`step_break` / `tool_result`，发帧前 flush 正文合批）
- [x] **G4.7 站点验收** — ✅ 2026-12-13（mock 模型上验证 fs_read / shell_execute / 工具不存在 / 非法 JSON 四条路径；真实 DeepSeek 配额耗尽，错误正确回填为 error 帧）

- [x] **G5.1 编排骨架** — ✅ 2026-12-14（`StrategyHandler` + `AbstractStrategyRouter` + `CasePipeline` + `AgentMessageContext`）
- [x] **G5.2 Agent 生命周期** — ✅ 2026-12-14（`AgentRun` + `AgentRunRegistry`；跨轮复用同一 SessionLog；cwd 变更重建工具；RUNNING 拒并发）
- [x] **G5.3 提示词装配 + 意图分类** — ✅ 2026-12-14（`SystemPromptAssembler` 身份/环境/意图三段 + 可注册 section；`AgentIntentClassifier` 四类正则，动作优先于疑问）
- [x] **G5.4 历史重建** — ✅ 2026-12-14（`ConversationHistory`：账本→消息投影；`rebuildCompletedTurns` 截掉崩在半路的残缺轮次）
- [x] **G5.5 四个节点 + 工厂** — ✅ 2026-12-14（Resolve/Intent/Dispatch/Collect；阻塞与流式共用节点）
- [x] **G5.6 站点验收** — ✅ 2026-12-14（四节点日志、同 agentId 同 sessionId、第二轮可见第一轮、cwd 切换生效、意图四类正确；新增 21 测试，全量 57 绿）

---

## 卡点笔记（用户/AI 随时追加，按时间倒序）

| 日期 | 小目标 | 卡点/发现/学到什么 |
| --- | --- | --- |
| 2026-12-14 | G4 收尾 | **测试源码丢失事故**：`ToolCallExecutorTest` / `ToolRegistryTest` / `ReactLoopAgentTest` 三个类的 `.java` 从工作区消失，只剩 `target/test-classes` 里的 `.class`（surefire 报告还写着全绿）。补回来的做法：`javap -p` 读出方法名与签名，按签名重写用例。**教训：`target/` 是 gitignore 的，编译产物不能当源码证据；「上次跑绿了」在源码丢了以后等于没验证过。以后提交前先 `git status -uall` 确认测试文件在暂存区。** 另：原文档写「5 个单测」但实际全量是 13 个（4+5+4） |
| 2026-12-13 | G4 | **ReAct 的本质就是一个 while**。整站写下来最能说明问题的是 `ReactLoopAgent`：普通对话走一步就 `turnEnd`，带工具时只是 `stepEnd`，把结果塞回上下文再转一圈。另外两个坑：①工具执行必须永不抛异常，模型幻觉工具名是常态；②发工具帧前必须先 flush 正文合批，否则时间线错乱。 |
| 2026-12-10 | G4.1 | **项目默认 `skipTests=true`**：`mvn test` 会打 “Tests are skipped”，必须带 `-DskipTests=false` 才真跑；差点把“静默成功”当成测试通过。 |
| 2026-12-08 | G3.4 | **SSE 打通**：meta/reasoning/chunk/finish/done 帧序正确，70 条事件 seq 单调。Review 修掉两处语义问题：①chunk kind 必须用 `text-delta`/`reasoning-delta`（原版取值）；②chunk 不是 surface 事件——投影只保留完整消息，否则 reasoning 会被当正文追加进气泡。补 SessionLog 测试 5 个、流式用例断言 finish/reasoning/错误路径。|
| 2026-11-27 | G2.5 | **端到端首次打通**：assistant 真实回复落地。核心坑：①订阅异步性——subscribe 返回≠数据到了，忘 await 返回永远空对象 ②接口隔离断在最后一米：AgentApi 注入实现类而非 IAgentUseCase ③拼写 User/Use 三连 ④异常消息碎渣（info:"provider"）≠ 可读错误。**事件：learning-journal.md 曾被误删，从 236b3fe 恢复——日志是存档点，commit 前别动它** |
| 2026-11-26 | G2.4 | **"写完了"≠"验证过了"**：920 行适配器零测试。SubmissionPublisher 是协议无关的生产者-消费者桥（adapter 生产→桥→订阅者），口试三道 1错2半3不知道后补课 |
| 2026-11-24 | G2.2 | **Maven reactor 教训**：`mvn -pl domain compile` 报"types 包不存在"——`-pl` 单模块模式下依赖从本地仓库 ~/.m2 解析，工程从未 install 过 → 必须带 `-am`（also-make 连带编译依赖模块）或先全量 install。**另有硬核知识**：工具调用的参数 JSON 也是流式逐片吐出的（ToolCallDelta 存在的原因） |
| 2026-11-24 | G1.4 | **控制台拷贝事件**：把原版 3300 行控制台拷进 static/ 充数 → 触发唯一硬性禁令 → 撤回重写。教训：①静态页是第 14 站的实现体，不是配置 ②git `AD/AM`：commit 提交的是暂存区不是工作区，删文件不清 add（`git restore --staged`）③Spring Boot 内建静态资源映射（classpath:/static → index.html 欢迎页） |
| 2026-11-23 | G1.1 | 首次启动失败：IDEA 直接跑 Run 按钮没激活 `standalone` profile → 回落 default → default 数据源是原版作者的局域网 MySQL（192.168.1.108:13306）→ Connection refused。**教训：读日志先看最早的 WARN（`No active profile set`），再看 Caused by 链的最底部（`Connection refused`）；启动类代码本身没问题** |
