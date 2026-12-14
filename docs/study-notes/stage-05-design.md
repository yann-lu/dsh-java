# 第 05 站 · 策略树、提示词与 Agent 生命周期（设计方案）

> 状态：**已实现并验收通过**（2026-12-14）  前置：第 04 站（tag `stage-04`）
> 本文件记的是**方案与取舍**（为什么这么设计、砍掉了什么）；实现细节与踩坑见 `stage-05.md`。

---

## 一、这一站到底解决什么

第 04 站结束时，`AgentUseCase` 是这样一个东西：

```java
public AgentMessageResponseDTO sendMessageStreaming(request, deltaSink, reasoningSink, toolCallSink, finishSink) {
    // 180 行：建 SessionLog → 建工具注册表 → new 执行器 → 调循环 → 投影 → 转 DTO
}
```

能跑，但有三个硬伤，都是**结构问题**，加注释救不了：

| 硬伤 | 现象 | 根因 |
| --- | --- | --- |
| **没有生命周期** | 同一 `agentId` 说第二句话，模型完全不记得第一句 | 每次请求 `new SessionLog(sessionId)`，跑完就扔 |
| **流程不可拆** | 想加「审批前置」「意图分流」，都得在一个 180 行方法里插 if | 流程和执行焊死在一起 |
| **提示词是写的死字符串** | `system` 字段直接填 `"user"`，模型不知道自己是谁、在哪、该干什么 | 没有提示词装配这一层 |

所以第 05 站要做三件事，缺一件都不算完成：

1. **把流程拆成可组合的节点**（策略树/责任链）
2. **让 Agent 有生命周期**（跨轮复用同一个实例与事件账本）
3. **把提示词变成装配出来的**（身份 + 运行时环境 + 本轮意图）

> 一句话：**第 04 站让 Agent 会动手，第 05 站让 Agent 记得住、并知道自己是谁。**

---

## 二、技术点清单

### 2.1 策略树（责任链的一种变形）

原版叫「策略树 / 用例编排」，本质是**线性责任链**：

```
Resolve → Intent → Dispatch → Collect → 结果
```

| 组件 | 职责 | 关键点 |
| --- | --- | --- |
| `StrategyHandler<I,C,O>` | 单个节点契约 | `apply` 返回 **null = 继续**，**非 null = 终止并作为结果** |
| `AbstractStrategyRouter` | 节点基类 | 把「下一个是谁」固定成构造期字段，子类只写 `doApply` |
| `CasePipeline` | 推进器 | 推进、打日志、异常收敛、上下文清理、防环 |

**为什么用「返回 null 就继续」而不是 `boolean isDone()`**：
节点天然知道自己这步产不产出结果。Resolve 只负责准备实例，它没有「响应」可给；Collect 才有。用一个返回值同时表达「做完了吗」和「结果是什么」，比再加一个方法少一处可以撒谎的地方。

**为什么 `next()` 不能自己递归推进**：
如果节点内部 `for/while` 推进，它就得知道「什么时候算结束」「怎么把上下文传下去」——那等于把管线的职责搬进每个节点。推进只发生在 `CasePipeline` 里一处。

**踩坑（实测撞到的）**：末端节点的 `next()` 默认返回自己，管线如果只判断「next 是否为 null」就会在终点自旋，最后被步数上限当成「接成环」——错误信息指向环，真实原因是「走到头了但没人产出结果」。所以 `StrategyHandler` 必须有一个 `isEnd()` 标记，管线靠它认终点。

**防环**：节点接错线（A→B→A）会让管线无限跑。用一条硬上限（32 步）兜住，超了直接报错。

### 2.2 泛型三件套 `I / C / O` 的真正作用

不是为了复用，是为了**让「Resolve 塞进去的东西 Collect 能拿到」这件事在编译期被检查**。

上下文类型写错，编译不过，不用等运行期 `ClassCastException`。

### 2.3 上下文（`AgentMessageContext`）

一轮对话里各节点共享的可变状态 + 四条输出通道。

| 字段 | 谁写 | 谁读 |
| --- | --- | --- |
| `agent` | Resolve | Intent / Dispatch / Collect |
| `intent` | Intent | Dispatch（决定提示词） |
| `template` / `systemPrompt` / `turnResult` | Dispatch | Collect |
| 四个 sink | 工厂构造时注入 | Dispatch 调，节点不改 |

**sink 为什么挂在上下文上**：流式和非流式走同一条管线，区别只是 sink 有没有实体。非流式传空实现，节点代码一行都不用改——这是第 04 站「sink 全给空操作」做法的延续。

**为什么实现 `Closeable`**：保证 `finishSink` 一定被调用过（SSE 的 `finish` 帧来源）。缺了它前端永远等不到收尾。幂等，避免重复推帧。

### 2.4 Agent 生命周期（`AgentRun` + `AgentRunRegistry`）

这是本站在**事件溯源**上的关键一步。

```
AgentRunRegistry (单例)
   └─ Map<agentId, AgentRun>
          ├─ sessionId      ← 稳定，前端可拿它重连
          ├─ SessionLog     ← 跨轮复用！第二轮的 user 接在第一轮 turnEnd 后面
          ├─ cwd
          ├─ ToolRegistry   ← 绑定 cwd，随 cwd 变化整体重建
          ├─ ToolCallExecutor
          └─ Phase (IDLE / RUNNING)
```

三个设计决定，每个都有理由：

**① key 是 `agentId` 而不是 `sessionId`**
`sessionId` 是**结果**——创建实例时才产生，客户端一开始并不知道。`agentId` 是**客户端给的**，是「我要跟哪个助手说话」的标识。用结果当 key，调用方无从查起。

**② `cwd` 变化必须重建工具，不能只改字段**
工具（`FsReadTool`/`FsWriteTool`）在**构造时就把 `Path` 捕获进字段**了。改 `AgentRun.cwd` 对已建好的工具毫无影响。表现是「切了目录，文件还是写到老的里面」——这种 bug 极难查，因为两边代码看着都对。

**③ `Phase.RUNNING` 时直接拒绝并发**
流式 sink 是**单实例字段**，同一 Agent 同时接两条流会互相覆盖——后到的请求把 delta 推到错误的连接上，症状是「回复少了一半」。宁可明确报错，也不要静默串流。不排队，因为排队会让前端毫无反馈地干等。

**没有淘汰**：Map 会一直长。本地单用户场景没问题；多实例部署必须外置（第 07 站持久化会顺带解决——实例可以从事件日志重建）。

### 2.5 事件账本 → 对话历史（`ConversationHistory`）

第 04 站每次请求从一条 user 消息起步，所以「重建历史」这个问题不存在。一旦跨轮复用 SessionLog，第二轮就必须把第一轮重新喂给模型。

**为什么不直接缓存 `List<Message>`**：
那样内存里同时存在「事件流」和「消息列表」两份真相。一旦不一致（漏记一条事件、缓存被改），你无法判断谁对。事件是既成事实，消息列表是它的投影——需要时投影一次，成本极低（千级事件遍历）。

**取哪几类事件**：

| 事件 | 进历史？ | 理由 |
| --- | --- | --- |
| `UserMessage` | ✅ | 用户说的 |
| `AssistantMessage` | ✅ | 模型说的，**含 ToolCallBlock 的那条必须留** |
| `ToolResult` | ✅ | 还原成 `role=tool` 消息 |
| `AssistantChunk` | ❌ | 增量原料，内容已含在 AssistantMessage 里 |
| `ToolCall` | ❌ | 内容已在 AssistantMessage 的 ToolCallBlock 里 |
| 轮/步边界、Generic | ❌ | 不是对话内容 |

**最容易漏的一点**：带 `tool_call` 的 assistant 消息必须保留。下一轮的 tool 消息靠 `tool_call_id` 与它配对；只留 tool 不留 assistant，模型会看到一个「来历不明」的工具结果，多数供应商直接 400。

**`rebuildCompletedTurns`**：只到最后一个 `turnEnd` 为止。上一轮如果崩在半路，账本尾部会留下「有 tool_call 但没有 tool 结果」的残缺消息——原样发出去同样会被拒。

### 2.6 提示词装配（`SystemPromptAssembler`）

system prompt 是模型行为的**唯一软约束**。不告诉它 cwd，它就去猜路径；不告诉它这轮是任务，它只聊天不动手。

三段结构，按必要性分层：

```
① 身份     恒定（你是谁、风格如何）        ← 永远有
② 运行环境  cwd / 相对路径基于此解析        ← 永远有
③ 意图指令 本轮该不该用工具 / 该不该反问    ← 按意图加
```

**为什么按需加而不是全塞**：每多一段指令，模型的注意力就被稀释一点。寒暄时塞「优先用工具」，它会去翻目录——所以 CHAT 反而是**反向约束**（明确说不要调工具）。

**为什么做成可注册的 section**：第 12/13 站的插件要能往提示词里加自己的段落。写死的话插件只能改我的代码；现在是 `registerSection` 一行的事。

### 2.7 意图分类（`AgentIntentClassifier`）

四类：`CHAT` / `CODE_QUESTION` / `TASK_EXECUTION` / `CLARIFICATION`。

**为什么用正则而不是再调一次模型**：分类结果只用来挑提示词。为它付一次模型调用的钱和延迟不划算。而且「分类错了会怎样」的代价很低——最多少一句工具提示，模型仍会自己判断。

**判定顺序不能换**（这里有两个真坑）：

1. **整句寒暄才算 CHAT**，不能写成「包含寒暄词」。否则「你好，帮我改一下代码」会退化成闲聊，工具指令不注入，模型开始不动手。
2. **动作优先于疑问**。「为什么这段代码报错，帮我修一下」是要动手的，不是要讲解。顺序反了它只会讲不会做。
3. 兜底：短句当闲聊，长句当任务描述。

**边界（必须写清楚）**：**它只影响提示词，不决定权限**。哪怕它把「删库」判成了 CHAT，第 06 站的审批门禁该拦还是拦。启发式规则永远判不全，拿它做权限判断就是安全事故。

### 2.8 增量落库

会话复用后 SessionLog 是**一条持续变长的流**。如果每轮都「整本账 append 一遍」，库里会出现两份 `seq=1..N`，回放时同一句话渲染两次。

所以 `AgentRun` 记一个 `persistedSeq`，每轮只落 `seq > persistedSeq` 的增量。`restore()` 重建实例时把 `persistedSeq` 设为 `lastSeq`——恢复出来的事件本来就在库里，不能再落一遍。

### 2.9 多轮下的 turn 号

`turn` 从账本推导（已有几个 `turnEnd` 就是第几轮），而不是写死 1。同一个 SessionLog 上第二轮如果还叫 `turn=1`，事件回放就分不清哪条 assistant 属于哪一轮。

---

## 三、数据流

```
POST /api/agent/stream
   │
   └─ AgentStreamApi（SSE 适配，不变）
        └─ AgentUseCase.sendMessageStreaming      ← 只剩校验 + 选管线 + 执行
             └─ AgentMessageFactory.streamingPipeline(sinks)
                  │
                  └─ CasePipeline.execute(request)
                       │
                       ① Resolve ────────────────────────────────
                       │   registry.resolve(agentId, cwd)
                       │   ├ cwd 变了 → 重建工具（updateCwd）
                       │   └ phase==RUNNING → 拒绝
                       │   写 context.agent
                       │
                       ② Intent ────────────────────────────────
                       │   classifier.classify(text) → CHAT / TASK / ...
                       │   写 context.intent
                       │
                       ③ Dispatch ──────────────────────────────
                       │   tryEnterRunning()
                       │   写账本：userMessage + turnStart
                       │   重建历史：rebuildCompletedTurns() + 本轮 user
                       │   装配提示词：身份 + cwd + 意图指令
                       │   ReactLoopAgent.run(template, system, conversation, ...)
                       │     └ step_break / tool_result → context.toolCallSink
                       │   写 context.turnResult
                       │   finally → backToIdle()   ← 漏了这行会永久卡死
                       │
                       ④ Collect ───────────────────────────────
                           maxTurn() → 只投影本轮
                           ToolCall + ToolResult 按 callId 配对
                           增量落库（seq > persistedSeq）
                           → AgentMessageResponseDTO（终点）
```

`CasePipeline` 的 `finally` 里 `context.close()` → 保证 `finishSink` 一定被调过（SSE 的 `finish` 帧来源）。

---

## 四、与原版的差异（砍掉了什么，为什么）

| 原版 | 本站 | 理由 |
| --- | --- | --- |
| `AgentMessageDynamicContext` | `AgentMessageContext` | 只留必需的 4 个字段；原版还有 approvalMode、sandboxRoots 等，留到 06 站 |
| `AgentRunLifecycle`（create/resume/get/cancel/updateCwd/configureApprovalMode） | `AgentRunRegistry`（resolve/find/updateCwd/cancel/restore） | 接口形状对齐，但 `cancel` **不做线程中断**——04 站的循环是同步跑完的，没有可中断的令牌。真正的取消要等第 08 站 |
| `Inbox` 投递 + `kick()` 异步驱动 | 方法内同步跑完一轮 | SSE 的工作线程本身就是异步的，不必再套一层 |
| `Phase`（Idle/Running/Maintenance） | 只留 Idle/Running | Maintenance 是压缩/落库用的，第 07 站补 |
| `WorkspaceRegistryService`（工作区 CRUD/排序） | 不做 | 属于第 10 站「工作区·终端」的范围 |
| 10 个并行工具调用 | 串行 | 第 04 站已登记为未竟事项 |

---

## 五、验收方式

### 5.1 单测（新增 4 个类，21 个用例）

| 测试类 | 锁住什么 |
| --- | --- |
| `CasePipelineTest` | 返回 null 继续 / 非 null 终止 / 上下文必关 / 无结果要报错 / 防环 |
| `AgentIntentClassifierTest` | 整句寒暄 / 寒暄+任务不算闲聊 / 动作优先 / 空消息 |
| `ConversationHistoryTest` | tool_call 的 assistant 必须留 / 残缺最后一轮要截掉 |
| `AgentMessagePipelineTest` | **同一 agentId 复用 sessionId** / 第二轮能看到第一轮 / 不同 agentId 隔离 / 提示词带 cwd / 并发被拒 / 增量落库不重复 |

### 5.2 接口验收（本地 mock）

```bash
python3 scripts/mock-llm.py &                   # 3500
LLM_BASE_URL=http://127.0.0.1:3500/v1 java -jar ... --server.port=8091
```

| # | 验什么 | 期望 |
| --- | --- | --- |
| 1 | 同一 `agentId` 连发两句 | 返回**同一个 sessionId**；第二轮的 mock 回复能说出第一轮内容 |
| 2 | 日志 | 出现 `[Resolve]` `[Intent]` `[Dispatch]` `[Collect]` 各两轮 |
| 3 | 同一 agentId 换 cwd | 日志 `[Resolve] ... 切换工作目录 A → B`，`pwd` 结果显示新目录 |
| 4 | 意图分类 | `你好`→CHAT；`帮我改一下`→TASK；`原理是什么`→QUESTION；`你好，帮我改`→TASK |
| 5 | 事件 seq | 落库 seq 唯一且连续（没有重复 = 没整本重写） |

---

## 六、面试点（本站能讲的三件事）

1. **为什么 `ReactLoopAgent` 不能直接管多轮，要多一个 `AgentRun` 壳？**
   循环负责「一轮内怎么想怎么动手」，实例负责「几轮之间记住什么」。混在一起，重试/续写/取消都没地方挂。

2. **多轮对话的历史为什么从事件账本投影，而不是缓存消息列表？**
   事件是既成事实，消息列表是投影。缓存两份 = 两份真相，不一致时无法判断谁对。投影成本是千级遍历，可以忽略。

3. **为什么意图分类不能用来做权限判断？**
   它是正则启发式，永远判不全。判错就丢权限或越权，是安全事故。它只影响提示词这种软约束；权限走独立硬门禁（06 站审批 + 沙箱）。

---

## 七、待你确认的三个点

1. **`AgentRunRegistry` 不做淘汰**（Map 一直长）——本地够用，但要不要现在就加个上限？
2. **`cancel()` 不做线程中断**，只把状态放回 IDLE——接受这个「假取消」吗？（真取消在第 08 站）
3. **意图分类的四类**是否够用？要不要现在就把 `CLARIFICATION` 的触发条件收紧（现在只在明显求建议时命中）？
