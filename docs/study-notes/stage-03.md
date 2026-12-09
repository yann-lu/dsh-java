# 第 03 站学习笔记 — SSE 流式对话与会话事件日志

> 日期：2026-11-28 ~ 2026-12-09 · tag `stage-03` · 上一站：[stage-02](stage-02.md)

---

## 一、这一站的目标

**一句话**：把「等模型答完再返回」升级成「边生成边推送」，同时把对话过程记成一条可回放的事件流。

完成标志（roadmap 原文，全部达成）：

- ✅ `curl -N /api/agent/stream` 收到 `meta → chunk/reasoning → finish → done`
- ✅ 事件 seq 单调递增，最后一条是 `TURN_END`
- ✅ `SessionLog` / `DeltaBatch` 有单元测试
- ✅ 页面能区分实时帧与 `done` 对账数据（`/sse.html`、`/debug.html`）
- ✅ tag `stage-03`

**明确不做**：工具调用（04）、JDBC 落库与恢复（07）、会话复用（04）、正式控制台（14）。

---

## 二、技术方案

### 数据流（两条通道）

```text
① 实时通道（低延迟，不持久）
POST /api/agent/stream
  → AgentController           返回 SseEmitter（HTTP 线程立即释放）
  → AgentStreamApi            独立线程：meta → chunk/reasoning → finish → done
      ↳ AgentUseCase.sendMessageStreaming(request, deltaSink, reasoningSink, toolCallSink, finishSink)
          ↳ ILlmRuntimePort.stream(...) : Flow.Publisher<StreamChunk>
              ↳ 每片 TextDelta / ReasoningDelta 同时做两件事：
                 a) 调 sink 推给 SSE
                 b) 写一条 AssistantChunk 事件

② 事件通道（持久真相，可回放）
SessionLog（内存 WAL，seq 单点分配）
  → appendBatch → ISessionEventStore（现在是 InMemory，07 换 JDBC）
  → SurfaceProjector（事件 → 渲染操作，回放用）
```

### 六个关键决策

| # | 决策 | 为什么 |
| --- | --- | --- |
| 1 | SSE 是旁路，不读事件表 | 事件表负责「持久真相 + 回放」，SSE 负责「低延迟渲染」；`done` 帧带全量 DTO 对账兜底。两者混在一起，推送会被存储延迟拖垮 |
| 2 | `SseEmitter(0)` + 15s `:keepalive` | 0 = 不限超时（一轮可能远超默认 30s）；心跳 comment 防代理/前端看门狗把空闲连接掐断 |
| 3 | 60ms `DeltaBatch` 合批 | 逐 token 推帧会让前端逐帧重渲染；按时间窗合成稍大的分片，人眼无感、网络写频率降下来 |
| 4 | 用例四个 sink，`sendMessage` 是空 sink 退化调用 | 阻塞版和流式版共用一条收流路径，事件记录不会各自漂移；chat 本来就是 agent 的退化形态 |
| 5 | seq 由 `SessionLog.append` 单点分配 | 事件工厂的 seq 恒为 0；位置只有日志知道。一把锁保证单会话全序，第 07 站换 `UNIQUE(session_id, seq)` |
| 6 | chunk 不进 surface | chunk 是实时素材，不是回放渲染真相；混进去会把 reasoning 追加进助手气泡（原版同样把 chunk 排除在 surface 外） |

---

## 三、核心代码与讲解

### 3.1 用例：边收边推，仍然阻塞到流结束（`AgentUseCase.sendMessageStreaming`）

```java
// onNext 三分支：正文 / 思考 / 工具（04 站接）
if (item instanceof StreamChunk.TextDelta td && !td.text().isEmpty()) {
    sessionLog.append(SessionEventFactory.assistantChunk(turn, step, td.text(), "text-delta"));
    deltaSink.accept(td.text());
} else if (item instanceof StreamChunk.ReasoningDelta rd && !rd.text().isEmpty()) {
    sessionLog.append(SessionEventFactory.assistantChunk(turn, step, rd.text(), "reasoning-delta"));
    reasoningSink.accept(rd.text());
}
// 流结束后、拼 DTO 前：finishSink.run() —— 保证 finish 帧排在 done 前
```

讲解：

- **「流式」体现在 sink 回调，不是返回时机**：方法仍 `await` 到流结束才返回 DTO；调用方必须放独立线程（`AgentStreamApi` 的线程池）。
- **事件粒度 ≠ 帧粒度**：每个 delta 都记一条事件（真相细），SSE 按 60ms 合批（传输粗）。一次实测：66 条 chunk 事件只对应 17 个 frame。
- **失败也记 `AssistantMessage`**：空内容也留一条，审计/回放不缺段；`TurnEndReason.Error` 记录失败原因。

### 3.2 SSE 适配：帧序列与线程模型（`AgentStreamApi`）

```java
SseEmitter emitter = new SseEmitter(0L);
emitter.onCompletion(() -> closed.set(true));
emitter.onTimeout(emitter::complete);
emitter.onError(error -> closed.set(true));

streamExecutor.execute(() -> {           // 业务线程
    startHeartbeat(...);                 // 15s comment
    sendEvent("meta", {agentId});
    AgentMessageResponseDTO response =
        agentUseCase.sendMessageStreaming(..., finishSink);
    sendDone(emitter, response);         // 全量 DTO 对账
    emitter.complete();
});
```

帧格式：

```text
event: meta       data: {"agentId":"..."}
event: reasoning  data: {"content":"..."}
event: chunk      data: {"content":"...","index":0}
event: finish     data: {}
event: done       data: {"agentId","sessionId","status","messages","messageCount","totalChunks","error"?}
event: error      data: {"error":"异常类名","message":"..."}   // 仅异常路径
```

讲解：

- **meta 只带 agentId**（与原版一致）：`sessionId` 在用例内部生成，done 帧才拿得到。
- **`finish` 在用例的 `finishSink` 里发、`done` 在用例返回后发**：顺序由调用链保证。
- **模型级失败不走 `error` 帧**：路由失败被编码成 `Finish(Error)`，正常走 `finish → done(error)`；`error` 帧只给异常（例如线程池拒绝、序列化失败）。
- **客户端断开**：`send` 抛异常 → `closed=true`，后续帧不再写；但用例没有取消机制，这一轮仍会跑完。
- **线程池**：cached + daemon，每条流占一个线程；与原版一致，没有 `@PreDestroy` 关闭（daemon 让 JVM 能退出）。

### 3.3 合批：被动缓冲，不另起线程（`DeltaBatch`）

```java
synchronized void accept(String delta) {
    if (delta == null || delta.isEmpty()) return;
    buffer.append(delta);
    if (System.currentTimeMillis() - lastFlushAt >= 60) flush();
}
synchronized void flush() {
    if (buffer.isEmpty()) return;
    String content = buffer.toString(); buffer.setLength(0);
    lastFlushAt = now();
    sender.accept(content);          // 锁内发网络：客户端慢会反压模型线程
}
```

- 没有后台定时器：下一个 delta 到达时才检查窗口，收尾时显式 `flush()`，实现简单且不额外占线程。
- 文本/思考两个 buffer 各自保序；跨通道顺序不做保证（前端分开渲染，不影响）。

### 3.4 事件日志与存储：从内存到 JDBC 的缝

```java
public synchronized SessionEvent append(SessionEvent event) {
    long seq = ++lastSeq;
    SessionEvent withSeq = withSeq(event, seq);   // record 不可变，按类型重建
    events.add(withSeq);
    return withSeq;
}
```

- `SessionLog`：请求级内存 WAL；`appendBatch` 收尾一次性落账；`restore` 留给 07 站。
- `ISessionEventStore`：`append / appendBatch / readAll / readAfter / listHeaders`；内存实现是 `ConcurrentHashMap<sessionId, List<SessionEvent>>`。
- 当前是 **all-or-nothing**：流结束后才写 store，进程中途崩则整轮事件丢失；第 07 站换「逐条异步镜像」才有崩溃韧性。
- `SurfaceProjector` 只投影 `USER_MESSAGE / ASSISTANT_MESSAGE / TOOL_RESULT`；一次实测渲染操作数 = 2。

---

## 四、踩坑速查

| # | 坑 | 教训 |
| --- | --- | --- |
| 1 | chunk kind 写成 `text` / `reasoning` | 原版取值是 `text-delta` / `reasoning-delta`；payload 语义要对齐，否则下游还要映射 |
| 2 | 把 chunk 当 surface 事件逐片 Append | reasoning 会混进助手气泡；chunk 是 SSE 素材，回放真相只有完整消息 |
| 3 | `SseEmitter` 用默认超时 | 默认 30s 会掐断长回合；设 0 + 15s 心跳 |
| 4 | finish 帧忘记在 done 前发 | 顺序在 `AgentStreamApi` 收尾逻辑里，别让用例返回后再补 |
| 5 | 模型失败就发 `error` 帧 | `Finish(Error)` 是正常值对象，走 `done.error`；`error` 帧只给异常 |
| 6 | 客户端断开后仍猛写 | `send` 失败置 `closed`；但没有取消，业务线程会继续跑完本轮 |
| 7 | `done` 带全量历史 | 现在 sessionId 每请求新建，天然只有本轮；会话复用后必须补「当前回合裁剪」 |
| 8 | 以为「写完 = 验证过」 | 根 POM 默认 `skipTests=true`；必须 `mvn -DskipTests=false test` |

---

## 五、自测题

1. SSE 为什么不直接读事件表来推？两条通道各自会怎么坏？
2. `SseEmitter(0)` 和 15s keepalive 分别解决什么问题？
3. DeltaBatch 为什么要 60ms 合批？为什么事件不跟着合批？
4. 为什么 `sendMessage` 能直接委托 `sendMessageStreaming`？
5. seq 为什么必须由 SessionLog 分配，而不是事件工厂？
6. 为什么 chunk 不是 surface 事件？混进去会发生什么？
7. （加分）客户端断开后，服务端这一轮会怎样？要真正取消还缺什么？

---

## 六、未竟事项 → 去向

| 事项 | 去向 |
| --- | --- |
| 工具帧 `step_break` / `tool_result`、`toolCallSink` 真正接线 | 第 04 站 |
| 会话复用（agentId 复用、sessionId 稳定） | 第 04 站 `AgentRun` |
| JDBC 事件存储 + `restore` 回放 | 第 07 站 |
| `done` 当前回合裁剪（原版 `DonePayloads`） | 第 04/05 站 |
| 正式 Web 控制台 | 第 14 站 |
| 请求级取消 / 客户端断开停止执行 | 第 06 站（协作式取消） |
