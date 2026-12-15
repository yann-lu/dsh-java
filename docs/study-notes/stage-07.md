# 第 07 站 · 持久化、恢复与上下文压缩

> 状态：**已实现并验收通过**（2026-12-15）  前置：第 06 站（tag `stage-06`）
> 本文件记：本站解决什么、方案与取舍、砍掉了原版哪些东西、踩坑与自测题。

---

## 一、这一站解决什么

前六站所有会话状态都在内存里：进程一停，事件账本、Agent 实例、审批待办全部消失；
而且历史会无限增长，迟早把上下文窗口撑爆。

这一站做四件事：

| # | 能力 | 落点 |
| --- | --- | --- |
| 1 | 事件逐条落库 | `JdbcSessionEventStore`（替换第 03 站的内存实现） |
| 2 | 重启后按 `agentId` 恢复 | `AgentResolveNode` 的「恢复或新建」 + 会话头表 |
| 3 | 控制台只读查询 | `ConversationQueryService` + `HarnessConsoleController` |
| 4 | 超阈值自动压缩 | `BasicCompactionEngine` + `Loop` 的 `SessionEventType.SESSION_COMPACT` |

---

## 二、关键设计

### 2.1 落库存的是「事件」，不是「消息」

- 事件是既成事实，只能追加，不能改删；
- 消息列表、控制台视图、发给模型的 history 都是**投影**；
- 投影错了可以重算，事件写坏了无法挽回——所以只有一份真相。

第 05 站 `Collect` 节点已经在「按轮增量落库」了（`persistedSeq` 记到哪了），
本站只是把 `ISessionEventStore` 的实现从内存换成 MySQL，**领域与用例零改动**。

### 2.2 `seq` 的归属与幂等

- `SessionLog` 在内存里分配 `seq`（锁内 `lastSeq + 1`）；
- 存储层用 `UNIQUE(session_id, seq)` 提供全序 + 幂等；
- 恢复时 `persistedSeq = lastSeq`，避免把库里已有事件再插一遍；
- 一个会话同一时刻只允许一个 RUNNING 实例（第 05 站那条并发拒绝），写者唯一 → 不会撞号。

### 2.3 会话头（`harness_session_header`）

列表页和「按 agentId 恢复」只扫热表：

```
sessionId → 查 harness_session_header（agent_preset = agentId，created_at DESC 取最近 1 条）
         → 拿 sessionId 去事件表 readAll
         → SessionLog.restore(events)
         → AgentRunRegistry.restore(...)   (persistedSeq = lastSeq)
```

hash 里 `agentId` 映射到 `agent_preset` 列（schema 已有该列，不改表）。
cwd 变更时同步 `saveHeader`，否则恢复会回到旧目录。

### 2.4 事件的 JSON 编解码（`SessionEventCodec`）

事件是 sealed interface 的十种 record 变体，`payload_json` 列只有一列：

```json
{"seq":12,"time":1734100000000,"type":"user/message",
 "payload":{"turn":2,"step":1,"message":{...}},"surface":{"op":"append"}}
```

为什么手写而不是 Jackson 多态注解：注解会把 Jackson 带进 types 模块（插件契约包要保持干净），
手写则存储格式显式可见、坏数据能给明确报错（`decode` 失败直接抛——静默跳过会让人以为
会话「少了一段」却查不出原因）。

### 2.5 上下文压缩：压前 3/4，留最近 1/4

```
对话历史超过 pressure-threshold-tokens（默认 100000）
且消息数 >= min-messages-to-compact（默认 6）
  → 取前 3/4（保留至少 1 条）
  → LLM 生成摘要（纯文本请求，不走 ReAct、不带工具）
  → 追加 Generic(SESSION_COMPACT) 事件：{summary, coversThroughSeq}
  → 之后重建历史：seq <= coversThroughSeq 的事件跳过，最前面放一条摘要消息
```

一个容易错的设计点：**压缩事件写在「上一轮结束之后、本轮开始之前」**。
`Dispatch` 里把 `compactIfNeeded` 放在写 `userMessage` 之前——否则压缩事件会落在本轮
事件之后，下一轮重建历史时它还没被 TurnEnd 包住。

**压缩是优化不是正确性**：摘要器失败/超时只跳过本轮，会话照常继续。
`ConversationHistory` 遇到解不出的坏摘要就忽略它，原历史照常可见。

### 2.6 控制台查询（只读）

- `GET /api/harness/console/sessions` — 会话头 + 事件数 / lastSeq / 消息数
- `GET /api/harness/console/sessions/{sessionId}/messages` — 整段消息视图（审计用，含被压缩原文）
- `GET /api/harness/console/sessions/{sessionId}/events?afterSeq=` — 原始事件增量

消息视图展示的是**整段历史**（包括被压缩的原文），压缩事件单独渲染成 `summary` 一行：
控制台审计「发生过什么」，和模型看到的投影视图是两件事。

---

## 三、砍掉了什么（与原版对照）

| 原版 | 本站 | 理由 |
| --- | --- | --- |
| DAO + PO + Repository 三层（`IHarnessSessionDao`/`SessionEventPO`/`HarnessSessionRepository`） | 两个 `@Mapper` + 两个 row record + `JdbcSessionEventStore` | 只支持一种存储，三层转发不增加能力；换存储时换的是 `ISessionEventStore` 实现 |
| `PersistingSessionLog extends SessionLog` 逐条同步落库 | 保持「内存账本 + 轮末批量落库」 | 逐 chunk 同步落库 = 每条 SSE 增量一次 insert，代价大收益为零 |
| `SurfaceProjector` 完整 Append/Replace 投影 | 不扩投影；QueryService 单独做消息视图 | `Replace` 场景（压缩后替换）在第 14 站控制台才有消费者，现在只服务模型历史 |
| 5 张表全部落地（`harness_session` / `harness_task` 等） | 只读写 `harness_session_header` + `harness_session_event_log` | `task` 是第 08 站的；`harness_session` 旧任务轨不用 |
| `HarnessConfigValidator` | 不做 | Spring 配置绑定 + 启动失败已经能暴露配置错误，单独校验器没有新信息 |
| `ConversationQueryService` 的多层接口 + 分页 | 一个只读服务 + 3 个端点 | 本机单用户，够用 |

**保留的**：事件落库表结构、`UNIQUE(session_id, seq)`、按 agentId 恢复、`coversThroughSeq` 语义、
压缩保留 1/4、坏摘要降级。

---

## 四、踩坑笔记

1. **`@Component` 多构造器**：`AgentMessageFactory` 同时有 7 参（兼容单测）和 9 参（Spring）构造器，
   Spring 会去找无参构造然后报 `No default constructor found`——多构造器时必须给要用的那个加 `@Autowired`。
2. **压缩事件与 `TurnEnd` 的位置**：`rebuildCompletedTurns` 截到最后一个 `TurnEnd`。
   压缩写在 `TurnEnd` 之后、本轮还没结束时会被截掉——所以 `rebuildCompletedTurns` 把
   「最后一个 TurnEnd 之后的压缩事件」也补进切片，且投影时摘要永远排最前。
3. **摘要消息占一个位置**：第二次压缩计算 `coversThroughSeq` 时，上一次摘要消息也要算作一条消息
   （边界是上次压缩事件的 seq），否则会错位一条。
4. **MyBatis 映射 record 依赖 `-parameters`**：Spring Boot 父 POM 默认开启，本地能跑，但换构建工具时要注意。
5. **`harness_session_header.version` 是 NOT NULL**：手写 INSERT 要把它带上（默认 1）。
6. **中文 token 估算**：取 `chars/3` 的折中值，宁可早压一点。

---

## 五、验收记录（2026-12-15，本地 mock 模型 + MySQL）

```
1) 落库 + 查询
   POST /api/agent/stream {"agentId":"learn-07","message":"记住我叫小鲁","cwd":"/tmp"}
   GET  /api/harness/console/sessions
     → [{sessionId, agentId:"learn-07", cwd:"/tmp", eventCount:31, lastSeq:31, messageCount:2}]
   MySQL: harness_session_event_log 31 行，max(seq)=31；header.agent_preset=learn-07

2) 重启恢复（kill 进程 → 重新启动 → 同一 agentId 再问）
   日志出现 "[Resolve] 恢复会话 agentId=learn-07 sessionId=... 事件 31 条"
   done 帧 sessionId 与第一轮相同；模型答复：
     "我记得你之前说过：记住我叫小鲁；这次是第 2 句。"

3) 压缩（--harness.agent.compaction.pressure-threshold-tokens=5 --min-messages-to-compact=2）
   连发 3 条消息 → harness_session_event_log 出现 2 条 session/compact
   最新 payload: {"summary":"...","coversThroughSeq":33}
```

---

## 六、自测题

1. 为什么事件表存「事件」而不是「消息」？丢了某类事件会怎样暴露？
2. 恢复时为什么必须把 `persistedSeq` 设成 `lastSeq`？忘了会插出什么重复数据？
3. 为什么每次落库只写增量，而不是整本账重写？
4. `coversThroughSeq` 为什么必须回到事件流里算，而不是用消息下标？
5. 压缩事件为什么写在写本轮 `userMessage` 之前？写后面会怎样？
6. 摘要器失败时为什么选择「跳过本轮压缩」而不是「让本轮失败」？
