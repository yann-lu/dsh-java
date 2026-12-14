# 第 04 站 · ReAct 循环与工具系统

> 关站日期：2026-12-13 · tag `stage-04`

## 一、这一站的目标（含验收标志）

让 Harness 从「聊天机器人」变成「Agent 运行时」：模型能请求工具 → 系统执行 → 结果回填 → 模型继续推理。

验收标志：

| # | 验收项 | 结果 |
| --- | --- | --- |
| 1 | Agent 能调 `fs_read` 并基于文件内容回答 | ✅ |
| 2 | Agent 能调 `shell_execute` | ✅ |
| 3 | SSE 能看到 `step_break` / `tool_result` | ✅ |
| 4 | 工具超时 / 不存在有明确错误 | ✅（单测 + HTTP 实测） |
| 5 | `ToolCallExecutor` 有单元测试 | ✅ 5 个（另有 `ToolRegistryTest` 4 个、`ReactLoopAgentTest` 4 个） |
| 6 | 打 tag `stage-04` | ✅ |

验收可复现：`python3 scripts/mock-llm.py` 起本地 mock 模型（3500），应用指向
`LLM_BASE_URL=http://127.0.0.1:3500/v1` 跑 8091，按消息关键词自动切换四条剧本
（读文件 / shell / 工具不存在 / 非法参数），不依赖真实模型配额。

## 二、技术方案（数据流 + 关键决策）

```
AgentUseCase.sendMessageStreaming
  └─ AgentToolCatalog.createRegistry(cwd, shared)      ← 每会话一份工具实例
       └─ fs_read / fs_write / shell_execute
  └─ ToolCallExecutor(registry, sessionLog, timeoutMs)
  └─ ReactLoopAgent.run(...)
       ├─ step 1: GenerateOptions{messages, tools=registry.schemas()} → LLM 流
       │    ├─ TextDelta  → AssistantChunk 事件 + deltaSink(SSE chunk 帧)
       │    └─ ToolCallDelta → BlockAssembler 拼成 ToolCallBlock
       ├─ 有 tool_call？没有 → turnEnd(Completed)，结束
       └─ 有 → 逐个 ToolCallExecutor.execute
              ├─ append ToolCall 事件 + listener.onCall → SSE step_break 帧
              ├─ 查表 → 解析 JSON → 线程+超时执行
              ├─ append ToolResult 事件 + listener.onResult → SSE tool_result 帧
              └─ 结果包成 Message(role=tool) 塞回 messages
       └─ step 2: 带着变长的 messages 再请求 → 模型给最终答复 → turnEnd
```

关键决策：

1. **工具执行永不抛异常**。工具不存在 / 参数非法 / 超时 / 内部报错，全部变成 `error=true` 的结果回填给模型。理由：模型编造工具名是常态，抛异常会炸掉整个会话，而 Agent 的本质是「让模型看到错误并自救」。
2. **`role=tool` 消息必须回填上下文**。只执行不回填，模型下一轮看不到结果，会重复调同一个工具直到撞上步数上限。
3. **工具清单每步重发**。`registry.schemas()` 在每次 `GenerateOptions` 重建时填入，模板里其余 13 个字段原样沿用。
4. **工具在独立线程执行 + 超时**。`shell_execute` 可能阻塞，直接在驱动线程跑会让超时机制失效。
5. **每会话一份工具实例**。工具绑定了会话 cwd，天生有状态，不能全局共用一个实例 → `CompositeToolRegistry` 把 local（会话级）与 shared（全局）拼成一个视图。

## 三、核心代码与讲解

### 3.1 `ToolCallExecutor`：执行链

```java
public ToolResultBlock execute(long turn, long step, ToolCallBlock call, ToolLifecycleListener listener) {
    session.append(SessionEventFactory.toolCall(turn, step, call.id(), call.name(), call.arguments()));
    listener.onCall(...);                    // 界面先出卡片
    ToolExecutionResult result = runSafely(call);  // 查表 + 解析 + 带超时执行
    session.append(SessionEventFactory.toolResult(...));
    listener.onResult(...);
    return new ToolResultBlock(call.id(), result.content(), result.error());
}
```

`runSafely` 里四个失败分支各自对应一种现实：

| 分支 | 错误码 | 现实对应 |
| --- | --- | --- |
| `lookup` 为空 | `TOOL_NOT_FOUND` | 模型幻觉工具名，错误信息里附上可用工具清单 |
| JSON 解析失败 | `INVALID_ARGS` | 模型吐了半个 JSON / 非法语法 |
| `future.get` 超时 | `TIMEOUT` | 命令卡死 |
| 工具抛异常 | `TOOL_ERROR` | 工具实现 bug |

### 3.2 `ReactLoopAgent`：那个 while

```java
for (int step = 1; step <= MAX_STEPS; step++) {
    session.append(stepStart(turn, step));
    String streamError = collectStream(withStep(template, messages, registry), assembler, ...);
    if (streamError != null) { ...; return errorResult; }

    Message assistant = assembler.message(source);
    messages.add(assistant);
    session.append(assistantMessage(turn, step, assistant, usage));

    List<ToolCallBlock> calls = toolCallsOf(assistant);
    if (calls.isEmpty()) { turnEnd(Completed); return finalResult; }   // 普通对话就到这里

    for (ToolCallBlock call : calls) {
        ToolResultBlock r = executor.execute(turn, step, call, listener);
        messages.add(Message.createToolResult(call.id(), r.content(), r.isError()));
    }
    session.append(stepEnd(turn, step));
}
```

三个必须记住的点：

- **不要在这里 turnEnd**：工具跑完只是「一步」结束（`stepEnd`），回合还在继续。
- **`MAX_STEPS = 50` 是安全阀**：模型可能陷入「调工具 → 不满意 → 再调」的死循环，没人拦就是无限花钱。
- **`assistant` 消息要保留 `ToolCallBlock`**：回填的 `role=tool` 消息靠 `tool_call_id` 对应，assistant 里丢了 tool_call 就对不上了。

### 3.3 事件层扩展

新增两个事件变体（`SessionEvent.ToolCall` / `SessionEvent.ToolResult`）和对应 payload。

- `ToolCall` 不是 surface 事件：它不直接进对话气泡。
- `ToolResult` 是 surface 事件：界面上要能看到「调了什么、结果是什么」。

`SessionLog.withSeq()` 的 instanceof 链同步加两支——这是「seq 由日志分配」的代价，新增事件类型必须在这里登记，否则运行期抛 `Unknown SessionEvent variant`。

### 3.4 SSE 工具帧

`AgentStreamApi.sendToolFrame()`：`phase=call` → `step_break`，`phase=result` → `tool_result`。

发帧前先 `textBatch.flush()`：否则「工具已开始」的卡片会排在还没发出去的正文之前，时间线上看起来像工具先于模型说话发生了。

## 四、踩坑速查表

| 现象 | 原因 | 解法 |
| --- | --- | --- |
| `mvn test` 打 “Tests are skipped” 但 BUILD SUCCESS | 根 POM 默认 `skipTests=true` | 加 `-DskipTests=false` |
| 单测里 `SubmissionPublisher` 收不到数据 | 异步分发，测试方法先返回 | 改用 `Flow.Subscription` 同步投递 |
| 事件账本回放报 `Unknown SessionEvent variant` | 加了新事件类型但没在 `SessionLog.withSeq` 登记 | 加 instanceof 分支 |
| 前端看到正文出现在工具卡片之前 | 正文还压在 DeltaBatch 缓冲里 | 发工具帧前先 flush |
| 模型反复调同一个工具 | 工具结果没回填上下文 / 或回填时丢了 `tool_call_id` | 检查 `Message.createToolResult` 的 callId |

## 五、自测题

1. `ToolCallExecutor` 为什么要把「工具不存在」当成正常结果而不是异常？如果抛异常，用户看到的是什么？
2. `ReactLoopAgent` 里，为什么工具执行完只能 `stepEnd` 不能 `turnEnd`？
3. `CompositeToolRegistry.register()` 只往 local 写。想让一个工具对所有会话可见，该怎么写？
4. 如果 `MAX_STEPS` 去掉，一个「工具总是返回错误」的场景会怎样？
5. 为什么 `ToolCall` 不是 surface 事件，而 `ToolResult` 是？

## 六、未竟事项 → 去向

| 事项 | 去向 |
| --- | --- |
| 并行工具调用（同一步多个 tool_call 同时跑） | 第 05 站或后置 |
| PRE_TOOL_USE Hook / 审批门禁 / 沙箱 | 第 06 站 |
| 产物收集（写文件类工具的产物清单） | 第 06/07 站 |
| 会话复用（agentId 复用、sessionId 稳定） | 后续 AgentRun |
| `max_tokens` 截断续写 | 未做，当前按失败处理 |
| 更多工具（fs_grep / web / job / goal / todo / subagent） | 第 09–13 站按需补 |
| 真实 DeepSeek 模型验收 | 配额 2026-12-14 00:00 重置后补；本站在本地 mock 上完成全部链路验收 |
