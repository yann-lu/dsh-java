# 第 02 站学习笔记 — 领域模型与 LLM

> 结构约定：**目标 → 技术方案 → 核心代码（真实代码，逐段讲解）**。测试类与样板代码不收录，只在讲解中提及其验证意图。
> 日期：2026-11-24 ~ 11-28 · tag `stage-02` · 上一站：[stage-01](stage-01.md)

---

## 一、这一站的目标

**一句话**：让 `POST /api/agent/message` 穿过完整分层，真的调用一次大模型并返回文本——从这里开始，项目从"骨架"变成"活物"。

**完成标志（roadmap 原文，全部达成）**：

- ✅ `/api/agent/message` 返回助手文本
- ✅ 未配置 Key / 错误渠道时返回可读错误（不是空回复或 500 堆栈）
- ✅ `BlockAssembler` 有单元测试（7 个）+ SSE 解析桩测试（1 个）
- ✅ `types` 零 Spring 依赖
- ✅ tag `stage-02`

**明确不做什么（减法边界）**：SSE 推流（03）、会话持久化（03）、ReAct 循环（04）、工具（04）、策略树（05）、channelCode≠provider 的路由表（09）。

---

## 二、技术方案

### 数据流（一条消息的完整旅程）

```text
curl → AgentController (HTTP)
     → AgentApi (门面：异常→Response 语义)
     → AgentUseCase (用例：校验→组消息→调端口→收流→拼DTO)
     → ILlmRuntimePort (domain 接口)
     → InMemoryLlmRuntimePort (Map<provider, adapter> 路由)
     → DeepSeekAdapter (HTTP SSE → StreamChunk 溪流)
     → BlockAssembler (水滴攒回水桶 = Message)
     → AgentMessageResponseDTO (翻译回协议)
```

### 五个关键决策

| # | 决策 | 为什么 |
| --- | --- | --- |
| 1 | 消息 = 信封（Message）+ 信纸（ContentBlock 家族），不可变 record | 一条消息是异构块序列（说人话+发起工具调用可同条），结构化保存在源头，后面渲染/执行/回填不用重解析 |
| 2 | 端口-适配器两级路由：领域只认识 `ILlmRuntimePort`，厂商各自实现 `LlmAdapter` | 新增厂商 = 加一个 adapter + registerAdapter，领域零改动（"新增渠道零新 Bean"） |
| 3 | `stream()` 返回 `Flow.Publisher<StreamChunk>` 而非 String | SSE 直通（来一片推一片）+ 背压（request(n)）+ 惰性（订阅才发请求） |
| 4 | 错误编码进正常值对象：`Finish(Error(LlmFailure))` 也是流里的一帧 | 上层按 finish 语义分流即可，不必为每个错误建异常通道；可判断的状态优于抛出的异常 |
| 5 | 三层薄壳（Controller→AgentApi→UseCase），每层薄到透明 | 协议可换（gRPC）、trigger 不摸 domain 内部、用例是策略树/事务/审计的挂载点 |

### 依赖方向铁律

`trigger → api/case → domain ← infrastructure`，`domain → types`；types 是零 Spring 的契约层，插件未来只允许依赖它。

---

## 三、核心代码与讲解（按链路 5 段）

### 3.1 消息模型 —— Message 与 ContentBlock（types）

**核心代码**（`types/.../domain/model/entity/Message.java`）：

```java
public record Message(String id,
        String role,                      // 对模型协议：system/user/assistant/tool
        List<ContentBlock> content,       // 信纸：异构块列表
        MessageSource source) {           // 对领域逻辑：谁产生的
    public Message {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(role, "role");
        content = List.copyOf(content);   // 防御性拷贝：不可变承诺成立
        Objects.requireNonNull(source, "source");
    }
    public static Message createUser(List<ContentBlock> content, MessageSource source) {
        return new Message(UUID.randomUUID().toString(), "user", content, source);
    }
    // createAssistant / createToolResult 同构（按 callId 包 ToolResultBlock）
}
```

```java
// types/.../valobj/ContentBlock.java —— sealed 联合 + 工厂：
public sealed interface ContentBlock permits
        TextBlock, ReasoningBlock, ToolCallBlock, ToolResultBlock, ImageBlock {}
// MessageSource 同风格：sealed 接口 + 4 个嵌套 record
//   UserSource() / PluginSource(plugin) / ModelMessageSource(provider, model) / ToolMessageSource(callId)
```

**讲解**：

- **信封与信纸**：Message 管"谁在什么时候说的一句话"，ContentBlock 管"说的到底是什么"。四个静态工厂把"role 由场景决定"封装掉——调用方永远不手写 `"user"` 字符串。
- **role 和 source 是同一句话的两个视角**：`role` 给模型协议看（LLM API 只认 system/user/assistant/tool）；`source` 给领域逻辑看（渲染区分人话/模型话/插件话、审计追责、事件分类）。去掉 source，插件来源追踪和事件分类就断了。
- **`content = List.copyOf(content)`** 是 record 不可变承诺的标配：防御性拷贝挡住外部持有原 List 改一把的隐患。
- **sealed 的穷尽性**：`switch (block)` 漏一个变体编译不过——类型系统替你记住业务约定。ImageBlock 是后补的，补的瞬间所有 switch 报错提醒你逐个检查，这正是设计意图。

### 3.2 流式契约 —— ILlmRuntimePort 与 StreamChunk（domain）

**核心代码**（`domain/.../llm/adapter/port/ILlmRuntimePort.java`）：

```java
public interface ILlmRuntimePort {
    void registerAdapter(String provider, LlmAdapter adapter);   // 总闸上装插头
    void unregisterAdapter(String provider);
    List<LlmModelInfo> listModels(String provider);
    LlmResolvedModelInfo resolveModel(String provider, String model);
    Flow.Publisher<StreamChunk> stream(GenerateOptions options); // ← 领域唯一调模型的姿势
}
```

```java
// domain/.../llm/model/valobj/StreamChunk.java —— 流里 8 种水滴：
public sealed interface StreamChunk permits
        StreamChunk.BlockStart,       record BlockStart(int index, String blockType)
        StreamChunk.TextDelta,        record TextDelta(int index, String text)
        StreamChunk.ReasoningDelta,   // 思考过程增量（R1 类模型）
        StreamChunk.ToolCallDelta,    // 工具参数 JSON 也是逐片吐的！
        StreamChunk.BlockEnd,         record BlockEnd(int index, ContentBlock block)
        StreamChunk.Usage,            record Usage(TokenUsage usage)
        StreamChunk.Finish,           record Finish(FinishReason reason)
        StreamChunk.Retry { ... }
```

**讲解**：

- **为什么是 Publisher 不是 String**：① SSE 直通——第 03 站要来一片推一片，String 要攒一桶；② 背压——Subscriber 可 `request(n)`，2000 token 不灌爆内存；③ 惰性——订阅才发起 HTTP。
- **FinishReason 是 ReactLoop 的路标**：`Stop`=说完；`MaxTokens`=被截断（第 04 章续写 4 次的依据）；`ToolCalls`=模型要调工具（继续循环的信号）；`Error`=失败。第 04 站的 turn 循环本质就是"看路标决定下一步"。
- **`ToolCallDelta` 的存在最反直觉**：模型吐工具参数 JSON 也是一片一片的——所以下游必须有一个拼装器（3.3）。

### 3.3 BlockAssembler —— 水滴攒水桶（domain，第一个真逻辑类）

**核心代码**（`domain/.../llm/service/BlockAssembler.java`，测试 7 个全绿；主干）：

```java
public class BlockAssembler {
    private static final class PartialBlock {
        String blockType;
        StringBuilder text = new StringBuilder();
        String toolCallId, toolCallName;
        ContentBlock block;          // BlockEnd 设置后冻结
    }
    private final Map<Integer, PartialBlock> partials = new LinkedHashMap<>();
    private final List<Integer> order = new ArrayList<>();
    private TokenUsage usage;
    private FinishReason finish;

    public void push(StreamChunk chunk) {
        if (chunk instanceof StreamChunk.BlockStart bs) {
            if (!partials.containsKey(bs.index())) { order.add(bs.index()); partials.put(bs.index(), new PartialBlock(bs.blockType())); }
        } else if (chunk instanceof StreamChunk.TextDelta td) {
            PartialBlock p = ensure(td.index(), "text");
            if (p.block != null) return;          // first close wins：冻结后忽略迟到分片
            p.text.append(td.text());
        } else if (chunk instanceof StreamChunk.ToolCallDelta tcd) {
            PartialBlock p = ensure(tcd.index(), "tool-call");   // delta 先于 BlockStart 到达也能接
            if (tcd.id()   != null && !tcd.id().isEmpty())   p.toolCallId = tcd.id();
            if (tcd.name() != null && !tcd.name().isEmpty()) p.toolCallName = tcd.name();
            p.text.append(tcd.argumentsDelta());  // JSON 碎片在这里拼完整
        } else if (chunk instanceof StreamChunk.BlockEnd be) {
            PartialBlock p = ensure(be.index(), ...);
            if (p.block != null) return;
            p.block = be.block();                 // 成品块直接背书
        } else if (chunk instanceof StreamChunk.Usage u) { this.usage = u.usage(); }
          else if (chunk instanceof StreamChunk.Finish f) { this.finish = f.reason(); }
    }

    private PartialBlock ensure(int index, String blockType) {
        PartialBlock p = partials.get(index);
        if (p == null) { p = new PartialBlock(blockType); partials.put(index, p); order.add(index); }
        return p;
    }

    public List<ContentBlock> blocks() {
        List<ContentBlock> all = new ArrayList<>();
        for (int index : order) all.add(assemble(partials.get(index), index));  // 按 order 输出
        if (finish instanceof FinishReason.MaxTokens) {                          // 截断时残缺调用不可执行
            return all.stream().filter(b -> !(b instanceof ToolCallBlock)).toList();
        }
        return all;
    }

    public FinishReason finish() { return finish != null ? finish : new FinishReason.Stop(); }
    public Message message(MessageSource source) { ... }  // UUID + blocks() → assistant Message
}
```

**讲解**：

- **`ensure()` 是乱序防御的核心**：真实 SSE 可能 delta 比 BlockStart 先到。ensure 让"没见过的 index 现场建块"，内容一个字不丢。
- **冻结语义**：BlockEnd 背书的成品块（模型自己确认的）优先于拼出来的；之后迟到的 delta 一律忽略——**first close wins**。
- **空流设计决定（本站亮点）**：只有 Usage/Finish 时 `blocks()` 返回空表、`finish()` 保留语义。**不抛异常**——把"异常与否"编码进 FinishReason 让上层分流。事件溯源风格：可判断的状态优于抛出的异常。
- **MaxTokens 丢 ToolCallBlock**：截断的工具调用参数必然残缺，执行它比不执行更危险。
- **"无状态拼装器"**：每个请求 new 一个实例，不共享——并发安全靠隔离而不是锁。

### 3.4 DeepSeekAdapter.translateSse —— 协议翻译（920 行中的主干）

**核心代码**（`infrastructure/.../adapter/llm/deepseek/DeepSeekAdapter.java:604`，有同包桩测试验证）：

```java
private boolean translateSse(BufferedReader reader, SubmissionPublisher<StreamChunk> publisher) throws IOException {
    int nextIndex = 0;
    Integer textBlockIndex = null;
    List<OpenBlock> openBlocks = new ArrayList<>();
    // ... 首字节 10s 超时轮询：上游可能接受 stream=true 却永不吐数据 → return false 走非流式兜底
    while ((line = reader.readLine()) != null) {
        if (!line.startsWith("data:")) continue;            // SSE 空行/注释行直接跳过
        String data = line.substring(5).trim();
        if (data.equals("[DONE]")) {                        // 上游流结束标记
            // 关闭所有开着的块：BlockEnd(block.toContentBlock()) 逐个 submit
            if (pendingUsage != null) publisher.submit(new StreamChunk.Usage(pendingUsage));
            FinishReason finish = pendingFinish != null ? pendingFinish : new FinishReason.Stop();
            if (finish instanceof FinishReason.Stop && openBlocks.isEmpty()) {
                finish = new FinishReason.Error(new LlmFailure(
                        "model returned a completed response with no content",
                        LlmErrorCodes.EMPTY_RESPONSE));     // ★ 空响应不装成功，就地编成 Error
            }
            publisher.submit(new StreamChunk.Finish(finish));
            return true;
        }
        JsonNode chunk = objectMapper.readTree(data);       // 畸形 JSON → LlmAdapterException(MALFORMED_RESPONSE)
        for (JsonNode choiceNode : chunk.path("choices")) {
            JsonNode delta = choiceNode.path("delta");
            String content = delta.path("content").asText(null);
            if (content != null && !content.isEmpty()) {
                if (textBlockIndex == null) {               // 首个文本增量：现场开块
                    textBlockIndex = nextIndex++;
                    openBlocks.add(new OpenBlock(textBlockIndex, "text"));
                    publisher.submit(new StreamChunk.BlockStart(textBlockIndex, "text"));
                }
                // ... 累积进 OpenBlock 并 publisher.submit(new StreamChunk.TextDelta(textBlockIndex, content));
            }
            // reasoning_content / tool_calls 同构处理（各自开块、各自 Delta）
        }
    }
    throw new LlmAdapterException("SSE payload stream ended without [DONE]", LlmErrorCodes.STREAM_CLOSED);
}
```

**讲解**：

- **一个循环干五件事**：行过滤（`data:` 前缀）、终止检测（`[DONE]`）、JSON 解析、块生命周期管理（BlockStart/Delta/BlockEnd 三段式）、元信息帧（Usage/Finish）。SSE 协议层与 OpenAI 协议层在这里被同时"翻译掉"。
- **`SubmissionPublisher` 是生产者-消费者桥**（G2.4 口试错的，记牢）：`translateSse` 每解析一行 → `submit()` 一个 chunk；`stream()` 把 publisher 当 `Flow.Publisher` 返回；订阅它的是用例收流逻辑（本站）或 ReactLoopAgent（04 站）。**桥不关心水从哪来（哪家协议），只关心送给谁**。
- **空响应就地编成 `Finish(Error)`** 与 3.3 的空流设计决定呼应：adapter 层就把"假成功"消灭，下游永远拿到诚实语义。
- **首字节超时 + 非流式兜底（`doNonStreamFallback`）**：流式是优化不是信仰——上游不给流就退回一次性请求。
- **验证方式**：同包桩测试喂 5 行假 SSE（`data: {...}` × 2 + `data: [DONE]`），断言 chunk 序列精确等于 `[BlockStart, TextDelta("你"), TextDelta("好"), BlockEnd(TextBlock("你好")), Finish(Stop)]`——SSE 这条命脉不联网也被验证。（测试用反射调私有方法：**不为可测性放宽生产代码访问级别**。）

### 3.5 三层薄壳 + 收流模板 —— AgentUseCase（本站核心代码）

**核心代码 ①（`case/.../agent/AgentUseCase.java`，收流主干）**：

```java
// channelCode 回落：请求没说用哪个渠道 → 用配置的默认。这是业务规则，所以放用例层
String provider = StringUtils.isNotBlank(request.channelCode()) ? request.channelCode() : defaultProvider;
GenerateOptions options = new GenerateOptions(provider, defaultModel, "medium",
        List.of(userMessage), "user", null, 1.0, 192, null, sessionId, "", baseUrl, apiKey);

var assembler = new BlockAssembler();
var done = new CountDownLatch(1);
var error = new AtomicReference<Throwable>();

llmRuntimePort.stream(options).subscribe(new Flow.Subscriber<>() {
    @Override public void onSubscribe(Flow.Subscription s) { s.request(Long.MAX_VALUE); }
    @Override public void onNext(StreamChunk item) { assembler.push(item); }
    @Override public void onError(Throwable t)    { error.set(t); done.countDown(); }
    @Override public void onComplete()            { done.countDown(); }
});
try {
    done.await();                       // ★ 订阅是异步的！不等多半返回空对象
} catch (InterruptedException e) {
    Thread.currentThread().interrupt();
    error.compareAndSet(null, e);
}

// 错误三分流：谁错了、错成什么样，各有各的出口
String errorMessage = null;
FinishReason finishReason = assembler.finish();
if (error.get() != null) {                                    // ① 订阅层异常（网络/中断）
    errorMessage = "调用模型失败：" + error.get().getMessage();
} else if (finishReason instanceof FinishReason.Error failed) {  // ② 端口/适配器编进流里的业务失败
    errorMessage = "模型调用失败：" + failed.failure().message();
} else if (assembler.blocks().isEmpty()) {                    // ③ 真空响应
    errorMessage = "模型未返回任何内容";
}
return new AgentMessageResponseDTO(request.agentId(), sessionId, "idle", messages, null, errorMessage);
```

**核心代码 ②（`trigger/.../service/AgentApi.java`，异常翻译站）**：

```java
public Response<AgentMessageResponseDTO> sendMessage(AgentMessageRequestDTO request) {
    return execute(() -> agentUseCase.sendMessage(request));
}
private <T> Response<T> execute(Supplier<T> action) {
    try { return Response.success(action.get()); }
    catch (IllegalArgumentException e) { return Response.invalidArgument(e.getMessage()); }  // 请求方的错
    catch (RuntimeException e)         { return Response.internalError(e.getMessage()); }    // 系统的错
}
```

**核心代码 ③（`infrastructure/.../config/HarnessApplicationConfig.java`，装配 3 行精髓）**：

```java
@Bean
public ILlmRuntimePort llmRuntimePort(List<LlmAdapter> adapters) {   // 容器自动收集全部适配器
    InMemoryLlmRuntimePort runtime = new InMemoryLlmRuntimePort();
    adapters.forEach(a -> runtime.registerAdapter(a.providerId(), a));  // 新增渠道=加个 Bean，装配零改动
    return runtime;
}
```

**讲解**：

- **收流模板五要素**：assembler（桶）、latch（同步桥）、error ref（跨线程带回异常）、`request(Long.MAX_VALUE)`（拉全量）、`await()`。**第一版忘 await → 返回永远空对象**——"subscribe 返回 ≠ 数据到了"是流式编程第一课。
- **错误三分流的顺序有讲究**：订阅层异常（error ref）→ 流内业务失败（Finish(Error)）→ 真空响应。顺序错了会把人话吞成"模型未返回任何内容"——本次真实发生过（路由失败被空响应分支吞掉，`info:"provider"`/“模型未返回任何内容”差点盖住真话）。
- **channelCode 回落为什么放用例层**：端口是"插座"，只负责插上递来的插头；"用户没递就递默认的"是业务决策。层次感 = 谁拥有哪类决策。
- **DTO 翻译隔离**：ResponseDTO.messages 是 `List<Map<String,Object>>`（wire 格式），用例里 `toMessageMap()` 把 ContentBlock 翻成 `{"role","content"}`。**DTO 是协议对象，Message 是领域对象**——混用会让 case 和 trigger 互相污染（roadmap 坑第一条）。
- **三层为什么不能砍**：Controller 管 HTTP（换 gRPC 只换它）；AgentApi 是 api 契约的实现 + 异常翻译站；UseCase 是业务决策与未来策略树的挂载点。每层薄到几乎透明——**薄是可替换性的代价**。

---

## 四、踩坑速查（10 条）

| # | 坑 | 教训 |
| --- | --- | --- |
| 1 | Message 少 source 字段（javadoc 写了、record 没有） | **javadoc 会撒谎，签名不会**——`rg -A 6` 看 record 头 |
| 2 | `contents` vs 原版 `content` | 能同名就同名，否则 diff 永远飘红 |
| 3 | MessageSource 想当然写成 enum | 别猜形状看原版：sealed interface + 嵌套 records |
| 4 | `mvn -pl` 报"types 包不存在" | `-pl` 依赖走 ~/.m2；没 install 过必须 `-am` |
| 5 | 订阅后忘 await，返回空对象 | subscribe 返回 ≠ 数据到了；latch 是流式转同步的桥 |
| 6 | `IAgentUserCase` 拼写连错三次 | 接口名抄准；Refactor→Rename 趁早，拖一次成本翻倍 |
| 7 | AgentApi 注入实现类 | 接口隔离断在最后一米：trigger 依赖 case 契约 |
| 8 | 920 行零测试宣称"完成" | **"写完了"≠"验证过了"，中间那道坎叫测试** |
| 9 | javadoc 模板占位句 | 注释写"为什么"，模板句不如不写 |
| 10 | 路由失败被空响应分支吞掉（`info:"provider"`） | 错误消息要答三问：出了什么事/为什么/下一步干嘛；分流顺序就是语义 |

---

## 五、自测 9 题

1. 一条"查天气"消息在 types 里长什么样？四条消息怎么循环？（画）
2. `stream()` 为什么返回 `Flow.Publisher<StreamChunk>`？三个理由
3. BlockAssembler 空流为什么不抛异常？上层怎么区分"正常空"与"异常空"？
4. SubmissionPublisher 桥接了谁和谁？（必考）
5. channelCode 和 provider 的分工？什么时候分化？
6. 三层薄壳为什么不能砍成一层？
7. 收流模板五要素？
8. DTO 的 messages 为什么是 `List<Map>` 不是 `List<Message>`？
9. 错误三分流的顺序为什么不能换？

---

## 六、未竟事项 → 去向

| 事项 | 去向 |
| --- | --- |
| SSE 实时推流（本站的 latch 收流将被 SseEmitter 旁路取代） | 第 03 站 |
| SessionEvent / SessionLog 事件溯源、会话恢复 | 第 03 站 |
| ReactLoopAgent / Inbox / turn 循环（收流订阅者换人） | 第 04 站 |
| 策略树四节点（AgentMessageFactory 已就位未启用） | 第 05 站 |
| channelCode ≠ provider（harness_model_setting 路由表） | 第 09 站 |
| ResolvedRetryPolicy 真实生效（retryingStream 已留挂点） | 第 09 站 |
