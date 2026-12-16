# 第 08 站 · 任务生命周期

> 状态：**已实现并验收通过**（2026-12-16）  前置：第 07 站（tag `stage-07`）
> 本文件记：本站解决什么、方案与取舍、砍掉了原版哪些东西、踩坑与自测题。

---

## 一、这一站解决什么

前七站都是「对话」——一次请求进来，跑完一轮，返回。这一站把「对话」扩展成
**可提交、可审批、可排队、可执行的任务**：

```
CREATED ──► PENDING_APPROVAL ──► QUEUED ──► RUNNING ──► COMPLETED
   └────────────────────────────►│                   └──► FAILED
```

重点不是新模型能力，而是两件事：**状态机**与**事务边界**。

---

## 二、关键设计

### 2.1 两道审批门，别混

| 门 | 时机 | 回答的问题 | 实现 |
| --- | --- | --- | --- |
| **提交期审批** | 任务提交时 | 这条任务**能不能开始**？ | `TaskSubmissionService` + `TaskApprovalService` |
| **运行期审批** | 执行中每次调工具 | 这一次工具调用**要不要人点头**？ | 第 06 站 `RuntimeApprovalGate` + Broker |

提交时启用的工具命中权限矩阵（`shell_execute` / `fs_write`）→ 任务停在 `PENDING_APPROVAL`；
审批通过（`PENDING_APPROVAL → QUEUED`）才执行。**两道门都保留**：前者挡「不被允许开始」，
后者挡「开始了但这一步要单独确认」。

### 2.2 状态机：规则写在两处，各管一件事

- 代码里的 `HarnessStatus.canTransitionTo` —— 给人读、给单测断言；
- SQL 里的 `UPDATE ... SET status = to WHERE session_id = ? AND status = from`（CAS）——
  **并发下的唯一防线**：更新行数为 0 就是没抢到。

`HarnessExecutionService.executeSession` 的四条纪律：

1. **不在事务里跑模型**：状态迁移各自是一句小事务（CAS 一句 SQL），模型调用发生在
   `QUEUED→RUNNING` 和 `RUNNING→COMPLETED` 之间、事务之外。否则几分钟的 LLM 调用把连接占死。
2. **`PENDING_APPROVAL` 直接抛异常**：防绕过要在状态机入口拦，不能指望调用方自觉。
3. **CAS 抢执行权**：并发下只有一个人能把 `QUEUED` 改成 `RUNNING`；抢不到就重读状态给明确结果。
4. **审批通过 ≠ 执行成功**：执行端口返回失败或抛异常，都必须落 `FAILED`，不能卡在 `RUNNING`。

### 2.3 幂等

| 操作 | 重复调用时 |
| --- | --- |
| 审批已 `COMPLETED` 的任务 | 返回当前状态 `COMPLETED`，**不重跑**（假执行端口调用次数仍为 1） |
| `executeSession` 已 `COMPLETED` | 返回 `COMPLETED`，不重跑 |
| `executeSession` 正 `RUNNING` | 抛 `IllegalStateException("正在执行")` |
| 终态 `FAILED` 再执行 / 再审批 | 抛 `IllegalStateException` |

### 2.4 工具解析与默认值

- 请求带 `tools`：必须都是已知内置工具（`fs_read` / `fs_write` / `shell_execute`），否则 40000；
- 不带 `tools`：默认 `["fs_read"]`——安全集，不含需审批工具，所以默认任务直接 `QUEUED` 执行。

### 2.5 落库：两张表，一份 status 真相

- `harness_task`：`task_id, session_id, prompt, enabled_tools_json, submitted_at, status(镜像)`
- `harness_session`：`session_id, workspace_id, profile_code, resolved_model, status(权威)`

`status` **只认会话表这一份**，查询时 JOIN 出来；任务表的 status 列在同一事务里同步更新，仅作镜像。
`JdbcTaskRepository` 只有两处小事务：`save`（任务行 + 会话行）、`transition`（条件 UPDATE + 镜像列）。

---

## 三、砍掉了什么（与原版对照）

| 原版 | 本站 | 理由 |
| --- | --- | --- |
| 提交策略树 5 节点（Root/Profile/Tool/Permission/Enqueue）+ 3 个 Filter 接口 | 一个 `TaskSubmissionService` 里的四步顺序代码 | 规则一条不少，类少 9 个；提交是一次线性同步流程，用不着树 |
| `PermissionPolicyService` / `ApprovalPolicyService` / `PendingApprovalVO` 等 | 复用第 06 站 `PermissionMatrix` + 一行 `needsApproval` 判定 | 同一份规则不写两遍 |
| 执行画像强制审批（`harness.approval.required-profiles: [web]`） | 不实现 | 原配置里 web 画像必审批，会让「web 免审批任务」直接停在待审批——与本站验收 1 矛盾；画像现在只做必填校验 |
| 任务生命周期事件写进事件表（task/submitted 等） | 不写；状态以 `harness_session.status` 为准 | 写进 `harness_session_event_log` 会和 Agent 对话共享 `(session_id, seq)` 唯一键，要先解决 seq 归属，收益低；留到需要审计时再补 |
| `HarnessTaskQueueService` + `IHarnessTaskQueueRepository` 两层 | 合并进 `ITaskRepository` + `JdbcTaskRepository` | 没有真正的异步队列：本机模型同步跑完再返回 |
| `HarnessExecutionService` 单独调模型（`IModelExecutionPort`） | `AgentTaskExecutionPort` 复用 Agent 链路 | 复用 ReAct + 工具 + 落库，能力只多不少 |
| 待审批列表在 `GET /api/harness/approvals/pending` | 放 `GET /api/harness/tasks/pending`；`/api/harness/approvals/pending` 留给第 06 站运行期审批 | 两套审批面必须分开；不改第 06 站已发布的路径 |

**保留的**：状态机六状态、CAS 条件更新、事务边界（执行不在事务里）、幂等语义、防绕过异常、
两道审批门的分工、`POST /api/harness/approvals/{sessionId}/approve`。

---

## 四、踩坑笔记

1. **`@Bean` 出来的 `JdbcTaskRepository` 也能用 `@Transactional`**：Spring Boot 自动配了
   `DataSourceTransactionManager` + 事务代理，前提是类自身方法被代理调用（自调用不生效）。
2. **`switch` on enum 必须穷尽**：`PENDING_APPROVAL` 已在 `if` 里处理，switch 仍要列出分支，否则编译不过。
3. **执行端口抛异常也要转 FAILED**：`try/catch(RuntimeException)` 里做 `RUNNING→FAILED`，
   否则一次异常就让会话永远卡在 RUNNING。
4. **任务执行的 agentId 直接用 sessionId**：任务对话事件与第 07 站的事件日志天然对齐，
   用同一个 `GET /api/harness/console/sessions/{sessionId}/messages` 就能查到任务的对话。

---

## 五、验收记录（2026-12-16，MySQL + mock 模型）

```
1) 免审批提交
   POST /api/harness/tasks/submit {"profileCode":"web","prompt":"用一句话说明什么是 ReAct","workspaceId":"default"}
   → {"status":"COMPLETED","enabledTools":["fs_read"],"content":"你好，我是本地 mock 模型..."}

2) 含 shell_execute 提交 → 待审批
   POST ... {"tools":["shell_execute"]} → {"status":"PENDING_APPROVAL"}
   GET /api/harness/tasks/pending → 1 条待办
   POST /api/harness/approvals/{sessionId}/approve → {"status":"COMPLETED","content":"..."}
   再调一次 approve → {"status":"COMPLETED"}（幂等，不重跑）

3) 参数校验
   prompt 为空 → {"code":"40000","info":"prompt 不能为空"}

4) 落库
   harness_session: 2 行 status=COMPLETED（profile_code=web）
   harness_task:    2 行，enabled_tools_json 分别为 ["fs_read"] / ["shell_execute"]
```

防绕过（对 `PENDING_APPROVAL` 直接调 `executeSession` 抛异常）、执行失败落 `FAILED`、
并发 CAS、重复审批幂等由单测 `TaskLifecycleTest`（10 个用例）覆盖。

---

## 六、自测题

1. 提交期审批和运行期审批各挡什么？只留一个会漏掉什么场景？
2. 为什么 `executeSession` 不能加 `@Transactional`？加了会怎样？
3. 状态迁移为什么用 `UPDATE ... WHERE status = from` 而不是先查再改？
4. 两个线程同时调 `approve` 会发生什么？谁执行、谁返回什么？
5. 执行端口抛异常后必须把状态改成什么？如果忘了改，系统会出现什么症状？
6. 为什么任务执行的 `agentId` 直接用 `sessionId`？
