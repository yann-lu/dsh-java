package cn.xiaofuge.deepseek.harness.domain.session.event.service;

import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.TokenUsage;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ContentBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ImageBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ReasoningBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolCallBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolResultBlock;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.AssistantChunkPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.AssistantMessagePayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.PlanModeChangePayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionEventType;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceIntent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceOp;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TodoItemPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TodoWritePayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolCallPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.ToolResultPayload;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.TurnEndReason;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.UserMessagePayload;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 事件 ↔ JSON 的编解码器：落库前的最后一公里，恢复时的第一公里。
 *
 * <p><b>为什么手写而不是让 Jackson 直接序列化 SessionEvent</b>：sealed interface +
 * record 的默认多态序列化要靠 {@code @JsonTypeInfo} 注解，而那会把 Jackson 带进
 * types 模块（插件契约包必须保持干净）。手写的代价是十来种变体各写两段，
 * 收益是：存储格式显式可见、坏数据能给出明确报错、领域对象不需要任何序列化注解。</p>
 *
 * <p><b>格式</b>（payload_json 列的内容就是它）：</p>
 * <pre>
 * {"seq":12,"time":1734100000000,"type":"user/message",
 *  "payload":{"turn":2,"step":1,"message":{...}},
 *  "surface":{"op":"append"}}
 * </pre>
 *
 * <p>约定：{@code type} 一律写 wire name（{@code user/message}），与
 * {@code harness_session_event_log.event_type} 列取值一致，方便直接按类型查库。</p>
 *
 * @author luyan
 */
public final class SessionEventCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SessionEventCodec() {
    }

    // ── 编码 ─────────────────────────────────────────────────────

    public static String encode(SessionEvent event) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("seq", event.seq());
        root.put("time", event.time().toEpochMilli());
        root.put("type", event.type().wireName());
        ObjectNode payload = root.putObject("payload");

        if (event instanceof SessionEvent.TurnStart) {
            // 无字段
        } else if (event instanceof SessionEvent.TurnEnd e) {
            payload.set("reason", encodeReason(e.reason()));
        } else if (event instanceof SessionEvent.StepStart e) {
            payload.put("turn", e.turn());
            payload.put("step", e.step());
        } else if (event instanceof SessionEvent.StepEnd e) {
            payload.put("turn", e.turn());
            payload.put("step", e.step());
        } else if (event instanceof SessionEvent.UserMessage e) {
            payload.put("turn", e.data().turn());
            payload.put("step", e.data().step());
            payload.set("message", encodeMessage(e.data().message()));
        } else if (event instanceof SessionEvent.AssistantChunk e) {
            payload.put("turn", e.data().turn());
            payload.put("step", e.data().step());
            payload.put("chunk", e.data().chunk());
            payload.put("kind", e.data().kind());
        } else if (event instanceof SessionEvent.AssistantMessage e) {
            payload.put("turn", e.data().turn());
            payload.put("step", e.data().step());
            payload.set("message", encodeMessage(e.data().message()));
            if (e.data().usage() != null) {
                payload.set("usage", encodeUsage(e.data().usage()));
            }
        } else if (event instanceof SessionEvent.ToolCall e) {
            payload.put("turn", e.data().turn());
            payload.put("step", e.data().step());
            payload.put("callId", e.data().callId());
            payload.put("name", e.data().name());
            payload.put("arguments", e.data().arguments());
        } else if (event instanceof SessionEvent.ToolResult e) {
            payload.put("turn", e.data().turn());
            payload.put("step", e.data().step());
            payload.put("callId", e.data().callId());
            payload.put("name", e.data().name());
            payload.put("error", e.data().error());
            payload.put("content", e.data().content());
            payload.put("durationMs", e.data().durationMs());
        } else if (event instanceof SessionEvent.PlanModeChange e) {
            payload.put("mode", e.data().mode());
            if (e.data().plan() != null) {
                payload.put("plan", e.data().plan());
            }
        } else if (event instanceof SessionEvent.TodoWrite e) {
            ArrayNode todos = payload.putArray("todos");
            for (TodoItemPayload item : e.data().todos()) {
                ObjectNode node = todos.addObject();
                node.put("content", item.content());
                node.put("status", item.status());
            }
        } else if (event instanceof SessionEvent.Generic e) {
            payload.put("payload", e.payload());
        } else {
            throw new IllegalArgumentException("未支持的事件类型: " + event.getClass().getName());
        }

        SurfaceIntent surface = event.surfaceIntent();
        if (surface != null) {
            root.set("surface", encodeSurface(surface));
        }
        try {
            return MAPPER.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("事件序列化失败: " + e.getMessage(), e);
        }
    }

    // ── 解码 ─────────────────────────────────────────────────────

    public static SessionEvent decode(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            long seq = root.path("seq").asLong();
            Instant time = Instant.ofEpochMilli(root.path("time").asLong());
            SessionEventType type = SessionEventType.fromWireName(root.path("type").asText());
            JsonNode payload = root.path("payload");
            SurfaceIntent surface = decodeSurface(root.path("surface"));

            return switch (type) {
                case TURN_START -> new SessionEvent.TurnStart(seq, time);
                case TURN_END -> new SessionEvent.TurnEnd(seq, time, decodeReason(payload.path("reason")));
                case STEP_START -> new SessionEvent.StepStart(seq, time,
                        payload.path("turn").asLong(), payload.path("step").asLong());
                case STEP_END -> new SessionEvent.StepEnd(seq, time,
                        payload.path("turn").asLong(), payload.path("step").asLong());
                case USER_MESSAGE -> new SessionEvent.UserMessage(seq, time,
                        new UserMessagePayload(payload.path("turn").asLong(),
                                payload.path("step").asLong(),
                                decodeMessage(payload.path("message"))),
                        surface);
                case ASSISTANT_CHUNK -> new SessionEvent.AssistantChunk(seq, time,
                        new AssistantChunkPayload(payload.path("turn").asLong(),
                                payload.path("step").asLong(),
                                payload.path("chunk").asText(""),
                                payload.path("kind").asText("text-delta")));
                case ASSISTANT_MESSAGE -> new SessionEvent.AssistantMessage(seq, time,
                        new AssistantMessagePayload(payload.path("turn").asLong(),
                                payload.path("step").asLong(),
                                decodeMessage(payload.path("message")),
                                decodeUsage(payload.path("usage"))),
                        surface);
                case TOOL_CALL -> new SessionEvent.ToolCall(seq, time,
                        new ToolCallPayload(payload.path("turn").asLong(),
                                payload.path("step").asLong(),
                                payload.path("callId").asText(),
                                payload.path("name").asText(),
                                payload.path("arguments").asText(null)));
                case TOOL_RESULT -> new SessionEvent.ToolResult(seq, time,
                        new ToolResultPayload(payload.path("turn").asLong(),
                                payload.path("step").asLong(),
                                payload.path("callId").asText(),
                                payload.path("name").asText(),
                                payload.path("error").asBoolean(false),
                                payload.path("content").asText(""),
                                payload.path("durationMs").asLong()),
                        surface);
                case PLAN_MODE_CHANGE -> new SessionEvent.PlanModeChange(seq, time,
                        new PlanModeChangePayload(
                                payload.path("mode").asText("enter"),
                                payload.hasNonNull("plan") ? payload.path("plan").asText() : null));
                case TODO_WRITE -> {
                    List<TodoItemPayload> todos = new ArrayList<>();
                    for (JsonNode item : payload.path("todos")) {
                        todos.add(new TodoItemPayload(
                                item.path("content").asText(""),
                                item.path("status").asText("pending")));
                    }
                    yield new SessionEvent.TodoWrite(seq, time, new TodoWritePayload(todos));
                }
                default -> new SessionEvent.Generic(seq, time, type, payload.path("payload").asText(""));
            };
        } catch (Exception e) {
            throw new IllegalStateException("事件反序列化失败: " + e.getMessage(), e);
        }
    }

    // ── 内部：消息与内容块 ────────────────────────────────────────

    private static ObjectNode encodeMessage(Message message) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("id", message.id());
        node.put("role", message.role());
        ArrayNode content = node.putArray("content");
        for (ContentBlock block : message.content()) {
            content.add(encodeBlock(block));
        }
        node.set("source", encodeSource(message.source()));
        return node;
    }

    private static JsonNode encodeBlock(ContentBlock block) {
        ObjectNode node = MAPPER.createObjectNode();
        if (block instanceof TextBlock t) {
            node.put("type", "text");
            node.put("text", t.text());
        } else if (block instanceof ReasoningBlock r) {
            node.put("type", "reasoning");
            node.put("text", r.text());
        } else if (block instanceof ToolCallBlock c) {
            node.put("type", "tool_call");
            node.put("id", c.id());
            node.put("name", c.name());
            node.put("arguments", c.arguments());
        } else if (block instanceof ToolResultBlock r) {
            node.put("type", "tool_result");
            node.put("toolCallId", r.toolCallId());
            node.put("isError", r.isError());
            ArrayNode inner = node.putArray("content");
            for (ContentBlock child : r.content()) {
                inner.add(encodeBlock(child));
            }
        } else if (block instanceof ImageBlock image) {
            // 图片是 byte[]，统一交给 Jackson 处理，避免手写 base64 细节
            node.set("image", MAPPER.valueToTree(image));
            node.put("type", "image");
        } else {
            throw new IllegalArgumentException("未支持的内容块: " + block.getClass().getName());
        }
        return node;
    }

    private static ObjectNode encodeSource(MessageSource source) {
        ObjectNode node = MAPPER.createObjectNode();
        if (source instanceof MessageSource.UserResources) {
            node.put("kind", "user");
        } else if (source instanceof MessageSource.PluginSource p) {
            node.put("kind", "plugin");
            node.put("plugin", p.plugin());
        } else if (source instanceof MessageSource.ModelMessageSource m) {
            node.put("kind", "model");
            node.put("provider", m.provider());
            node.put("model", m.model());
        } else if (source instanceof MessageSource.ToolMessageSource t) {
            node.put("kind", "tool");
            node.put("callId", t.callId());
        } else {
            node.put("kind", "user");
        }
        return node;
    }

    private static Message decodeMessage(JsonNode node) {
        List<ContentBlock> content = new ArrayList<>();
        for (JsonNode block : node.path("content")) {
            content.add(decodeBlock(block));
        }
        return new Message(
                node.path("id").asText(),
                node.path("role").asText("user"),
                content,
                decodeSource(node.path("source")));
    }

    private static ContentBlock decodeBlock(JsonNode node) {
        return switch (node.path("type").asText()) {
            case "text" -> new TextBlock(node.path("text").asText(""));
            case "reasoning" -> new ReasoningBlock(node.path("text").asText(""));
            case "tool_call" -> new ToolCallBlock(
                    node.path("id").asText(),
                    node.path("name").asText(),
                    node.path("arguments").asText(""));
            case "tool_result" -> {
                List<ContentBlock> inner = new ArrayList<>();
                for (JsonNode child : node.path("content")) {
                    inner.add(decodeBlock(child));
                }
                yield new ToolResultBlock(node.path("toolCallId").asText(), inner,
                        node.path("isError").asBoolean(false));
            }
            case "image" -> MAPPER.convertValue(node.path("image"), ImageBlock.class);
            default -> new TextBlock(node.path("text").asText(""));
        };
    }

    private static MessageSource decodeSource(JsonNode node) {
        return switch (node.path("kind").asText("user")) {
            case "plugin" -> new MessageSource.PluginSource(node.path("plugin").asText("plugin"));
            case "model" -> new MessageSource.ModelMessageSource(
                    node.path("provider").asText("unknown"),
                    node.path("model").asText("unknown"));
            case "tool" -> new MessageSource.ToolMessageSource(node.path("callId").asText());
            default -> new MessageSource.UserResources();
        };
    }

    // ── 内部：渲染意图、结束原因、用量 ────────────────────────────

    private static ObjectNode encodeSurface(SurfaceIntent intent) {
        ObjectNode node = MAPPER.createObjectNode();
        if (intent.surfaceOp() instanceof SurfaceOp.Replace replace) {
            node.put("op", "replace");
            node.put("start", replace.start());
            node.put("end", replace.end());
        } else {
            node.put("op", "append");
        }
        if (intent.sourceEventSeqs() != null && !intent.sourceEventSeqs().isEmpty()) {
            ArrayNode seqs = node.putArray("sourceEventSeqs");
            intent.sourceEventSeqs().forEach(seqs::add);
        }
        return node;
    }

    private static SurfaceIntent decodeSurface(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return new SurfaceIntent(new SurfaceOp.Append(), null);
        }
        SurfaceOp op = "replace".equals(node.path("op").asText())
                ? new SurfaceOp.Replace(node.path("start").asLong(), node.path("end").asLong())
                : new SurfaceOp.Append();
        List<Long> seqs = new ArrayList<>();
        for (JsonNode seq : node.path("sourceEventSeqs")) {
            seqs.add(seq.asLong());
        }
        return new SurfaceIntent(op, seqs);
    }

    private static ObjectNode encodeReason(TurnEndReason reason) {
        ObjectNode node = MAPPER.createObjectNode();
        if (reason instanceof TurnEndReason.Completed) {
            node.put("kind", "completed");
        } else if (reason instanceof TurnEndReason.Aborted a) {
            node.put("kind", "aborted");
            node.put("reason", a.reason());
        } else if (reason instanceof TurnEndReason.Blocked) {
            node.put("kind", "blocked");
        } else if (reason instanceof TurnEndReason.Error e) {
            node.put("kind", "error");
            node.put("message", e.message());
            node.put("code", e.code());
        } else if (reason instanceof TurnEndReason.MaxTokens) {
            node.put("kind", "max_tokens");
        } else if (reason instanceof TurnEndReason.Interrupted) {
            node.put("kind", "interrupted");
        } else {
            node.put("kind", "completed");
        }
        return node;
    }

    private static TurnEndReason decodeReason(JsonNode node) {
        return switch (node.path("kind").asText("completed")) {
            case "aborted" -> new TurnEndReason.Aborted(node.path("reason").asText(""));
            case "blocked" -> new TurnEndReason.Blocked();
            case "error" -> new TurnEndReason.Error(
                    node.path("message").asText(""), node.path("code").asText("UNKNOWN"));
            case "max_tokens" -> new TurnEndReason.MaxTokens();
            case "interrupted" -> new TurnEndReason.Interrupted();
            default -> new TurnEndReason.Completed();
        };
    }

    private static ObjectNode encodeUsage(TokenUsage usage) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("inputTokens", usage.inputTokens());
        node.put("outputTokens", usage.outputTokens());
        if (usage.cacheReadTokens() != null) node.put("cacheReadTokens", usage.cacheReadTokens());
        if (usage.cacheWriteTokens() != null) node.put("cacheWriteTokens", usage.cacheWriteTokens());
        if (usage.reasoningTokens() != null) node.put("reasoningTokens", usage.reasoningTokens());
        return node;
    }

    private static TokenUsage decodeUsage(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        return new TokenUsage(
                node.path("inputTokens").asInt(0),
                node.path("outputTokens").asInt(0),
                node.has("cacheReadTokens") ? node.path("cacheReadTokens").asInt() : null,
                node.has("cacheWriteTokens") ? node.path("cacheWriteTokens").asInt() : null,
                node.has("reasoningTokens") ? node.path("reasoningTokens").asInt() : null);
    }
}
