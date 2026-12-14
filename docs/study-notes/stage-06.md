# 第 06 站 · 审批、Hook 与沙箱

> 状态：**已实现并验收通过**（2026-12-14）  前置：第 05 站（tag `stage-05`）
> 本文件记：本站解决什么、方案与取舍、砍掉了原版哪些东西、踩坑与自测题。

---

## 一、这一站解决什么

第 05 站结束时，Agent 能干活了：模型可以调 `shell_execute` 跑任意命令，可以 `fs_write` 写任意路径。
换句话说——**它已经能把自己（和你的电脑）搞坏了**，而系统里没有任何一道闸。

第 06 站要加三道闸，它们的职责完全不同，不能互相替代：

| 闸 | 回答的问题 | 实现 | 拒绝后的语义 |
| --- | --- | --- | --- |
| **审批（Approval）** | 这件事**要不要人点头**？ | `RuntimeApprovalGate` + `RuntimeApprovalBroker` | 挂起 → 人裁决 → 放行/拒绝 |
| **Hook** | 有没有**自动化规则**不让它做？ | `HookService` + `HookHandler` | 立即拦下，给模型原因 |
| **沙箱（Sandbox）** | 它有没有**越界**？ | `SandboxPolicy` + `DangerousCommandGuard` | 立即拒绝，不执行 |

一句话：**第 04 站让它会动手，第 05 站让它记得住，第 06 站让它不敢乱来。**

---

## 二、方案的形状（这一站最重要的是「三道闸的顺序」）

工具执行链变成这样：

```
查工具 → 解析参数 → PRE Hook → 审批门禁（可能阻塞）→ 执行 → POST Hook
```

顺序不是随手排的，每个位置都有理由：

1. **查工具 / 解析参数最前**：后面的闸都需要「工具名 + 参数」，而且这两步失败根本不该去打扰人；
2. **PRE Hook 在审批前**：自动化规则能判的事，不必占用人的注意力。Hook 拦了就直接回填原因；
3. **审批在最后一道**：它最慢（要等人），只在真要被拦住时才付这个代价；
4. **POST Hook 只观察**：结果已是既成事实，改了会破坏事件账本的一致性。

### 2.1 审批：为什么要「阻塞」而不是「异步回调」

`RuntimeApprovalGate.check()` 是**同步阻塞**的：Agent 的工作线程走到这里就停住，直到
`RuntimeApprovalBroker.resolve()` 把它唤醒，或 10 分钟超时。

- 阻塞的代价：占一个线程（SSE 工作线程池是按需伸缩的，可接受）；
- 异步的代价：ReAct 循环要被切成两半，「等审批」和「继续执行」之间要保存整个上下文，
  这是把第 08 站任务生命周期提前到本站来写，复杂度不划算。

**Broker 用 `CompletableFuture` 而不是 `wait/notify`**：一个 Broker 同时挂起多个会话的多个审批，
`Future` 天然是「一对一、一次性」的等待/唤醒原语，自带超时。

**超时必须 DENY**：等不到人不能一直挂——Agent 线程被占死、会话卡在 RUNNING。
`askHandler == null` 时也 DENY：装配漏了 Broker 是配置错误，配置错误必须往保守方向倒。

### 2.2 裁决四分支

| 裁决 | 行为 |
| --- | --- |
| `ALLOW_ONCE` | 放行这一次，下次还问 |
| `ALLOW_SESSION` | 本会话内记住该工具，不再问（记在**该会话的门禁实例**里，不跨会话） |
| `DENY` | 不执行，回填失败结果（`APPROVAL_DENIED`） |
| `CANCEL` | 与 DENY 同效，但前端可据词区分「拒绝」与「中断」 |

**为什么会话级放行是实例字段而不是全局静态**：否则 A 会话点了「本会话放行」，B 会话跟着受益——
一个很容易写出来、很难查出来的越权。

### 2.3 Hook：为什么最后只留了一个 `HookHandler`

原版有 `IHookService` + `HookDialect`（CLAUDE_CODE/DSH 两套协议）+ `CommandHook` + `HookMatcher`
+ `HookOutputMerger` + `LocalShellHookRunner` + `CompositeHookService`……十几个类，
本质是「让外部**脚本**按 Claude Code 的 JSON 协议参与拦截」。

我们不需要协议方言：**Java 里注册一个函数就是 Hook**。

```java
hooks.register(event -> event.point() == PRE_TOOL_USE && "shell_execute".equals(event.toolName())
        ? HookOutcome.block("禁止执行 shell")
        : HookOutcome.allow());
```

合并规则只有一条：**任何 handler 说拦就拦**。没有投票、没有优先级、没有「后者覆盖前者」——
安全边界上的规则越简单越不会错。

**handler 抛异常时按拦截处理（fail-closed）**：Hook 常常是安全审计，它坏了不代表这道检查可以跳过。
宁可这一轮工具调用失败并给出明确原因，也不要让坏掉的审计钩子静默放行。

### 2.4 沙箱：管空间，不管内容

- `SandboxPolicy`（三档 + 可写根）管**空间边界**：写文件必须在根内；shell 的 cwd 必须在根内，
  且命令文本不能出现 `cd /`、`sudo`、`mount`、`> /etc/...` 这类越界动作。
- `DangerousCommandGuard`（正则黑名单）管**内容危险**：`rm -rf /`、写块设备、fork 炸弹、`curl | sh`。

两层互补，缺一层都能绕：只做沙箱，`rm -rf .` 就把工作区删了；只做黑名单，`echo x > /etc/passwd` 就写出去了。

**它一定能被绕过**（拼接、编码、符号链接）。它的定位是「防手滑 + 防模型乱来」，
真正的隔离是容器/虚拟机的事——这句话要能在面试里讲出来，否则就是过度承诺。

**正则的一个真坑**：一开始用 `contains("cd /")`，会把 `cd /tmp` 也拦掉。
改成 `(^|[;&|]\s*)cd\s+(/|~|\$HOME)(\s|$|;|&|\|)` 才对。**正常操作被误伤，比漏拦更让人抓狂。**

### 2.5 可插拔缝（按你的要求保留的三处）

| 缝 | 为什么留 | 下一站在哪用 |
| --- | --- | --- |
| `RuntimeApprovalGate` | 执行器只认接口，不认识矩阵/Broker/REST | 第 15 站数字人远程审批 |
| `HookHandler` + `HookService` | 插件注册一个函数就参与拦截，执行器零改动 | 第 12 站 Java 插件 SPI |
| `ShellRunner` + `SandboxMode` | 换远程沙箱（E2B/容器）只写一个实现 | 第 14 站生产化 |

---

## 三、砍掉了什么（与原版对照）

| 原版 | 本站 | 理由 |
| --- | --- | --- |
| `IPermissionMatrixPort` + `PermissionMatrixVO` + `PermissionMatrixPort`（三件套） | 一个 `PermissionMatrix` record | 它只是「名字集合 + 一个 contains」，端口和 VO 不增加任何能力 |
| `IApprovalPolicyService` + `ApprovalPolicyService` + `ApprovalPolicyVO` + `ApprovalDecisionVO` + `IApprovalPolicyPort` | 不实现 | 那套是**提交期审批**（任务提交时决定状态），第 08 站有任务时再说 |
| `IPermissionPolicyService` + `PermissionAssessmentVO` 两个实现类 | 不实现 | 同上 |
| Hook 的方言/匹配器/命令行运行器/合并器（7+ 类） | `HookPoint` + `HookDecision` + `HookEvent` + `HookOutcome` + `HookHandler` + `HookService`（6 个**小**类） | 只保留「函数式注册 + 任一拦截」 |
| `ISandboxPolicyService` + `SandboxPolicyService` + `SandboxExecutionPolicy` + `SandboxPolicyRequest` + `SandboxExtraRootsRegistry` | `SandboxMode` + `SandboxPolicy` | 策略是「模式 + 根」两样数据，十行判定 |
| `SandboxedShellExecutor` / `SandboxedFsService` 两个 infra 适配器 | 判定直接进工具（`ShellExecuteTool`/`FsWriteTool`） | 工具本来就是「动作发起者」，多一层包装只多一次跳转 |
| `SandboxedFsService` 覆写 8 个方法 | 只拦 write | 读不改状态，没有拦的必要 |
| 数字人审批聚合 `AggregatingRuntimeApprovalGateway` | 不做 | 第 15 站 |
| `ApprovalQueryService` / `ApprovalCommandService` / 两套 Controller / API 门面 | 一个 `RuntimeApprovalController` | 审批是一次同步裁决，没有「流程」可编排 |

**保留的**：四分支语义、会话级放行、10 分钟超时 DENY、`requires_approval` 前置信号、
POST Hook 只观察、DENY 也要写 ToolResult——这些是行为契约，不是设计模式。

---

## 四、踩坑笔记

1. **`requires_approval` 必须在阻塞前发**。否则前端只看到卡片「挂住」，分不清是命令慢还是等人。
   实现上它是 `ToolLifecycleListener.onApprovalRequired`，在 `gate.check()` 之前触发。
2. **审批等待不能算进工具超时**。`gate.check()` 在派发线程上跑，工具执行才进带超时的线程池——
   否则「等人 10 分钟」会被 120 秒的工具超时打断。
3. **DENY 也要写 ToolResult**。否则会话回放里会出现「有 tool_call 没 tool_result」的断点，
   下一轮重建历史时模型会收到一条来历不明的工具结果。
4. **cwd 重建要沿用同一个门禁**。`updateCwd` 重建工具和执行器时如果新造门禁，
   「本会话已放行」的记忆就丢了——表现是切目录后同一个工具又问一次。
5. **沙箱路径用 `normalize()` 比较，符号链接能绕**。这是已知局限，不是 bug 报告。

---

## 五、验收记录（2026-12-14，本地 mock 模型）

```
1) 审批挂起 → 放行
   SSE: step_break(status=running) → step_break(status=requires_approval)
   GET  /api/harness/approvals/pending  → [{toolName:shell_execute, displayCommand:"pwd"}]
   POST /api/harness/approvals/{id}/resolve {"decision":"allow-once"}
   SSE: tool_result(success, exitCode=0) → chunk → finish → done

2) 审批拒绝
   POST ... {"verdict":"DENY"}
   SSE: tool_result(error, "需要人工审批，已被拒绝（未执行）")，会话正常收口

3) 沙箱越界（approvalMode=FULL_OPEN 绕过审批，直测沙箱）
   message: "越界执行" → tool_result(error,
     "[sandbox] 命令包含越界操作（匹配 ...cd\s+(/|~|$HOME)...），已拒绝")
```

Hook 的运行时拦截由单测覆盖（`ToolCallExecutorGuardTest.preHookBlock_skipsTool_andNeverAsksHuman`）：
目前没有任何 handler 注册，空注册表 = 全部放行，所以对既有行为零影响。

---

## 六、自测题（答不上来就回去重读对应小节）

1. 工具执行链为什么把「PRE Hook」放在「审批」前面？反过来的代价是什么？
2. `allow-session` 为什么必须记在门禁实例里，而不能放静态 Map？
3. `askHandler == null` 时为什么是 DENY 而不是 ALLOW？
4. 沙箱和危险命令守卫各管什么？举一个「只有沙箱能拦」和一个「只有守卫能拦」的例子。
5. Hook handler 抛异常为什么按拦截处理？什么场景下你会改成放行？
6. 如果要把审批改成异步（不阻塞线程），ReAct 循环需要动哪里？
