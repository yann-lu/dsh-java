# 第 05 站 · 策略树、提示词与 Agent 生命周期

> 关站日期：2026-12-14 · tag `stage-05`
> 方案与取舍见 `stage-05-design.md`；本文件记实现要点、踩坑与验收证据。

## 一、验收结果

| # | 验收项 | 结果 |
| --- | --- | --- |
| 1 | 对话走四节点管线，日志可见 | ✅ `[Resolve]` `[Intent]` `[Dispatch]` `[Collect]` |
| 2 | 同一 `agentId` 复用实例 | ✅ 两次请求返回同一 sessionId |
| 3 | 第二轮能看到第一轮上下文 | ✅ mock 回复「我记得你之前说过：…；这次是第 2 句」 |
| 4 | 不同 cwd 写/读文件正确 | ✅ `pwd` 分别返回 `dsh-ws-a` / `dsh-ws-b` |
| 5 | 意图分类正确 | ✅ 你好→CHAT，帮我改→TASK，原理是什么→QUESTION，你好+帮我改→TASK |
| 6 | 单测 | ✅ 21 个新用例；全量 57 个绿 |
| 7 | 打 tag `stage-05` | ✅ |

## 二、新增了什么

### domain

| 类 | 职责 |
| --- | --- |
| `agent/model/valobj/AgentIntent` | 四类意图 + `prefersTools()` |
| `agent/model/entity/AgentRun` | 活着的 Agent 实例：sessionId / SessionLog / cwd / 工具 / Phase / persistedSeq |
| `agent/service/AgentRunRegistry` | 按 agentId 存实例；resolve / updateCwd / cancel / restore |
| `agent/service/AgentIntentClassifier` | 正则意图分类 |
| `agent/service/ConversationHistory` | 事件账本 → 对话历史（含「截到最后一个 turnEnd」） |
| `agent/service/SystemPromptAssembler` | 身份 + 运行环境 + 意图指令，支持注册扩展段落 |

### case

| 类 | 职责 |
| --- | --- |
| `orchestration/StrategyHandler` | 节点契约（null 继续 / 非 null 终止 / isEnd） |
| `orchestration/AbstractStrategyRouter` | 节点基类，下一个固定成字段 |
| `orchestration/CasePipeline` | 推进器：推进/日志/异常收敛/关闭上下文/防环 |
| `orchestration/AgentMessageContext` | 本轮共享状态 + 四条 sink + finish 幂等 |
| `agent/AgentResolveNode` | 取实例、同步 cwd（重建工具）、拒绝并发 |
| `agent/AgentIntentNode` | 分类写上下文 |
| `agent/AgentDispatchNode` | 抢占实例 → 写账本 → 重建历史 → 装配提示词 → 跑循环 |
| `agent/AgentCollectNode` | 只投影本轮、按 callId 配对、增量落库 |
| `agent/AgentMessageFactory` | 接线（阻塞 / 流式两种形态共用节点） |
| `config/LlmRequestTemplateProvider` | 渠道配置 → 请求模板 |
| `config/AgentServiceConfig` | 领域服务的 `@Bean` 装配（领域类本身零注解） |

### 改造

`AgentUseCase` 从 180 行流程退化为薄壳：校验 → 选管线 → execute。

## 三、核心代码

### 3.1 管线推进（`CasePipeline`）

```java
StrategyHandler<I, C, O> handler = root;
int steps = 0;
while (handler != null && !handler.isEnd()) {
    steps++;
    if (steps > MAX_STEPS) {
        throw new IllegalStateException("… 超过 " + MAX_STEPS + " 步仍未产出结果，疑似节点接成了环");
    }
    O result = handler.apply(input, context);
    if (result != null) {
        return result;
    }
    handler = handler.next(context);
}
throw new IllegalStateException("管线 " + name + " 走到终点但没有节点产出结果");
```

### 3.2 跨轮复用（`AgentRunRegistry.resolve`）

```java
return runs.computeIfAbsent(agentId, id -> create(id, normalized(requestedCwd)));
// create: new SessionLog(UUID) + buildRegistry(cwd) + new ToolCallExecutor(...)
```

### 3.3 历史重建要点（`ConversationHistory`）

三类事件进历史，其余全跳过：

```java
UserMessage      → messages.add(e.data().message())
AssistantMessage → messages.add(e.data().message())   // 带 ToolCallBlock 的那条必须留
ToolResult       → messages.add(createToolResult(callId, TextBlock(content), error))
```

`rebuildCompletedTurns` 截到最后一个 `TurnEnd`，丢掉崩在半路的残缺轮次。

### 3.4 增量落库（`AgentCollectNode`）

```java
List<SessionEvent> incremental = session.events().stream()
        .filter(event -> event.seq() > agent.persistedSeq())
        .toList();
if (!incremental.isEmpty()) {
    sessionEventStore.appendBatch(session.sessionId(), incremental);
    agent.persistedSeq(incremental.get(incremental.size() - 1).seq());
}
```

## 四、踩坑速查表

| 现象 | 原因 | 解法 |
| --- | --- | --- |
| 管线报「疑似接成了环」，但明明只有两个节点 | 末端节点 `next()` 默认返回自己，管线在终点自旋 | `StrategyHandler` 加 `isEnd()`，管线靠它认终点 |
| `[Resolve]` 说切了目录，文件还写到老的里面 | 工具在构造时捕获了 `Path`，改 `AgentRun.cwd` 字段无效 | `updateCwd` 重建整份注册表与执行器 |
| 第二轮请求模型时历史是空的 | 用了 `rebuild()` 之外还得确认账本里确实写了 `AssistantMessage` | 检查 `Dispatch` 是否先 append 再跑循环 |
| 库里有重复 seq，回放时同一句话出现两次 | 每轮把整本账 `appendBatch` 一遍 | 记 `persistedSeq`，只落增量 |
| 「你好，帮我改一下」被判成闲聊，模型不动手 | 寒暄正则写成了「包含」而不是「整句匹配」 | 正则要求整句只有寒暄词（含标点） |
| 「为什么报错，帮我修」被判成问答 | 判定顺序把疑问放在动作之前 | 动作信号先于疑问信号 |
| Agent 永久卡在 RUNNING，重启才恢复 | `Dispatch` 抛异常但没 `backToIdle()` | `try/finally` 里必须放开实例 |
| 同一 agentId 两条流回复互相串 | sink 是单实例字段，并发覆盖 | `Phase.RUNNING` 时拒绝，不排队 |

## 五、自测题

1. 为什么 `StrategyHandler.apply` 用「返回 null 表示继续」而不是 `boolean isDone()`？
2. `AgentRunRegistry` 的 key 为什么是 `agentId` 而不是 `sessionId`？
3. 多轮历史为什么从事件账本投影，而不是缓存一个 `List<Message>`？
4. 带 `tool_call` 的 assistant 消息如果丢了，会出什么错？为什么是 400 而不是答错？
5. 为什么意图分类不能用来判断权限？
6. `cwd` 变化时只改 `AgentRun.cwd` 字段，为什么文件还会写到旧目录？
7. 会话复用后如果每轮都整本 `appendBatch`，回放会看到什么？
8. 为什么 `AgentMessageContext` 要实现 `Closeable`，且 `finish()` 要幂等？

## 六、未竟事项 → 去向

| 事项 | 去向 |
| --- | --- |
| 真正的取消（线程中断 / 取消令牌） | 第 08 站任务生命周期 |
| `Phase.MAINTENANCE`（上下文压缩、落库） | 第 07 站 |
| 工作区 CRUD / 排序 / 多工作区 | 第 10 站 |
| 实例淘汰（Map 无限增长） | 第 07 站持久化后可从事件重建，届时加 TTL |
| 插件往提示词加段落（`registerSection` 已留口子） | 第 12/13 站 |
| 并行工具调用 | 后置（04 站已登记） |
| 审批门禁 / 沙箱 | 第 06 站 |
