package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.cases.agent.AgentUseCase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A2A 协议 JSON-RPC 入口（第 16 站，简化实现）：
 * message/send、message/stream、tasks/get、tasks/cancel。
 * <p>contextId 复用同一个 Agent 会话（agentId = contextId），内部直接走 AgentUseCase。</p>
 */
@RestController
@RequestMapping("/a2a")
public class A2AController {

    private static final Logger log = LoggerFactory.getLogger(A2AController.class);

    private final AgentUseCase agentUseCase;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "a2a-worker");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<String, Map<String, Object>> tasks = new ConcurrentHashMap<>();

    public A2AController(AgentUseCase agentUseCase) {
        this.agentUseCase = agentUseCase;
    }

    @PostMapping
    public Object handle(@RequestBody(required = false) JsonNode request) {
        if (request == null || request.isMissingNode()
                || !"2.0".equals(request.path("jsonrpc").asText(null))
                || !request.hasNonNull("method")) {
            return errorResponse(idOf(request), -32600, "Invalid Request");
        }
        Object id = idOf(request);
        String method = request.path("method").asText();
        JsonNode params = request.path("params");
        return switch (method) {
            case "message/send" -> messageSend(id, params);
            case "message/stream" -> messageStream(id, params);
            case "tasks/get" -> tasksGet(id, params);
            case "tasks/cancel" -> tasksCancel(id, params);
            default -> errorResponse(id, -32601, "Method not found: " + method);
        };
    }

    private Object messageSend(Object id, JsonNode params) {
        String text = extractText(params.path("message"));
        if (text.isBlank()) {
            return errorResponse(id, -32602, "Invalid params: message with text parts is required");
        }
        String contextId = contextIdOf(params.path("message"));
        String taskId = "a2a_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        try {
            String output = runAgent(contextId, text);
            Map<String, Object> task = completedTask(taskId, contextId, output);
            tasks.put(taskId, task);
            return resultResponse(id, task);
        } catch (RuntimeException e) {
            Map<String, Object> task = failedTask(taskId, contextId, e.getMessage());
            tasks.put(taskId, task);
            return resultResponse(id, task);
        }
    }

    private Object messageStream(Object id, JsonNode params) {
        String text = extractText(params.path("message"));
        if (text.isBlank()) {
            return errorResponse(id, -32602, "Invalid params: message with text parts is required");
        }
        String contextId = contextIdOf(params.path("message"));
        String taskId = "a2a_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        SseEmitter emitter = new SseEmitter(600_000L);
        Map<String, Object> initial = new LinkedHashMap<>();
        initial.put("id", taskId);
        initial.put("contextId", contextId);
        initial.put("kind", "task");
        initial.put("status", Map.of("state", "working"));
        tasks.put(taskId, initial);
        executor.execute(() -> {
            try {
                emitter.send(SseEmitter.event().name("message").data(resultResponse(id, initial)));
                String output = runAgent(contextId, text);
                Map<String, Object> artifactUpdate = new LinkedHashMap<>();
                artifactUpdate.put("kind", "artifact-update");
                artifactUpdate.put("taskId", taskId);
                artifactUpdate.put("contextId", contextId);
                artifactUpdate.put("append", false);
                artifactUpdate.put("lastChunk", true);
                artifactUpdate.put("artifact", Map.of(
                        "artifactId", "art_" + taskId,
                        "name", "reply",
                        "parts", List.of(Map.of("kind", "text", "text", output))));
                emitter.send(SseEmitter.event().name("message").data(resultResponse(id, artifactUpdate)));

                Map<String, Object> completed = completedTask(taskId, contextId, output);
                tasks.put(taskId, completed);
                Map<String, Object> statusUpdate = new LinkedHashMap<>();
                statusUpdate.put("kind", "status-update");
                statusUpdate.put("taskId", taskId);
                statusUpdate.put("contextId", contextId);
                statusUpdate.put("status", Map.of("state", "completed"));
                statusUpdate.put("final", true);
                emitter.send(SseEmitter.event().name("message").data(resultResponse(id, statusUpdate)));
            } catch (Exception e) {
                Map<String, Object> failed = failedTask(taskId, contextId, e.getMessage());
                tasks.put(taskId, failed);
                try {
                    emitter.send(SseEmitter.event().name("message").data(resultResponse(id, failed)));
                } catch (Exception ignored) {
                }
            } finally {
                emitter.complete();
            }
        });
        return emitter;
    }

    private Object tasksGet(Object id, JsonNode params) {
        String taskId = params.path("id").asText("");
        Map<String, Object> task = tasks.get(taskId);
        if (task == null) {
            return errorResponse(id, -32001, "TaskNotFound: " + taskId);
        }
        return resultResponse(id, task);
    }

    private Object tasksCancel(Object id, JsonNode params) {
        String taskId = params.path("id").asText("");
        Map<String, Object> task = tasks.get(taskId);
        if (task == null) {
            return errorResponse(id, -32001, "TaskNotFound: " + taskId);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> status = (Map<String, Object>) task.get("status");
        String state = status == null ? "" : String.valueOf(status.get("state"));
        if (List.of("completed", "failed", "canceled").contains(state)) {
            return errorResponse(id, -32002, "TaskNotCancelable: " + taskId);
        }
        Map<String, Object> canceled = new LinkedHashMap<>(task);
        canceled.put("status", Map.of("state", "canceled"));
        tasks.put(taskId, canceled);
        return resultResponse(id, canceled);
    }

    private String runAgent(String contextId, String text) {
        AgentMessageRequestDTO request = new AgentMessageRequestDTO(
                contextId == null || contextId.isBlank() ? "a2a-" + UUID.randomUUID().toString().substring(0, 8) : contextId,
                null, null, null, text, null, "AUTO_APPROVE", null, null);
        AgentMessageResponseDTO response = agentUseCase.sendMessage(request);
        if (response.error() != null) {
            throw new IllegalStateException(response.error());
        }
        List<Map<String, Object>> messages = response.messages() == null ? List.of() : response.messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            Map<String, Object> message = messages.get(i);
            if ("assistant".equals(message.get("role"))) {
                Object content = message.get("content");
                return content == null ? "" : String.valueOf(content);
            }
        }
        return "";
    }

    private Map<String, Object> completedTask(String taskId, String contextId, String output) {
        Map<String, Object> task = new LinkedHashMap<>();
        task.put("id", taskId);
        task.put("contextId", contextId);
        task.put("kind", "task");
        task.put("status", Map.of("state", "completed"));
        task.put("artifacts", List.of(Map.of(
                "artifactId", "art_" + taskId,
                "name", "reply",
                "parts", List.of(Map.of("kind", "text", "text", output)))));
        return task;
    }

    private Map<String, Object> failedTask(String taskId, String contextId, String error) {
        Map<String, Object> task = new LinkedHashMap<>();
        task.put("id", taskId);
        task.put("contextId", contextId);
        task.put("kind", "task");
        task.put("status", Map.of("state", "failed", "message", error == null ? "failed" : error));
        return task;
    }

    private static String contextIdOf(JsonNode message) {
        String contextId = message.path("contextId").asText("");
        if (contextId.isBlank()) {
            for (JsonNode part : message.path("parts")) {
                String text = part.path("text").asText("");
                if (!text.isBlank()) {
                    break;
                }
            }
        }
        return contextId;
    }

    private static String extractText(JsonNode message) {
        if (message == null || message.isMissingNode()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        JsonNode parts = message.path("parts");
        if (parts.isArray()) {
            for (JsonNode part : parts) {
                String text = part.path("text").asText("");
                if (!text.isBlank()) {
                    if (sb.length() > 0) {
                        sb.append('\n');
                    }
                    sb.append(text);
                }
            }
        } else if (message.isTextual()) {
            sb.append(message.asText());
        }
        return sb.toString().trim();
    }

    private static Object idOf(JsonNode request) {
        if (request == null || !request.hasNonNull("id")) {
            return null;
        }
        JsonNode id = request.get("id");
        if (id.isIntegralNumber()) {
            return id.asLong();
        }
        return id.asText();
    }

    private static Map<String, Object> resultResponse(Object id, Object result) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("result", result);
        return response;
    }

    private static Map<String, Object> errorResponse(Object id, int code, String message) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("error", Map.of("code", code, "message", message));
        return response;
    }
}
