package cn.xiaofuge.deepseek.harness.infrastructure.adapter.mcp;

import cn.xiaofuge.deepseek.harness.domain.tool.mcp.IMcpClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * HTTP MCP 客户端（streamable-http / sse）：POST JSON-RPC 请求，兼容 JSON 与 SSE 两种响应体。
 */
public class HttpMcpClient implements IMcpClient {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15)).build();
    private final String transport;
    private final URI endpoint;
    private final Map<String, String> headers;
    private final long callTimeoutMs;
    private final AtomicLong nextId = new AtomicLong(1);
    private volatile boolean connected;

    public HttpMcpClient(String transport, String endpoint, Map<String, String> headers, long callTimeoutMs) {
        this.transport = transport == null ? "streamable-http" : transport;
        this.endpoint = URI.create(endpoint);
        this.headers = headers == null ? Map.of() : Map.copyOf(headers);
        this.callTimeoutMs = callTimeoutMs > 0 ? callTimeoutMs : 60_000L;
    }

    @Override
    public CompletableFuture<Void> connect() {
        try {
            request("initialize", Map.of(
                    "protocolVersion", "2024-11-05",
                    "capabilities", Map.of(),
                    "clientInfo", Map.of("name", "deepseek-harness-zero", "version", "0.1.0")))
                    .get(30, TimeUnit.SECONDS);
            notify("notifications/initialized", Map.of());
            connected = true;
            return CompletableFuture.completedFuture(null);
        } catch (Exception e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    @Override
    public CompletableFuture<Void> disconnect() {
        connected = false;
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public boolean isConnected() {
        return connected;
    }

    @Override
    public CompletableFuture<List<McpToolDescriptor>> listTools() {
        return request("tools/list", Map.of()).thenApply(result -> {
            List<McpToolDescriptor> tools = new ArrayList<>();
            JsonNode toolsNode = result.path("tools");
            if (toolsNode.isArray()) {
                for (JsonNode node : toolsNode) {
                    String name = node.path("name").asText();
                    String description = node.path("description").asText("");
                    Map<String, Object> schema = node.has("inputSchema")
                            ? objectMapper.convertValue(node.path("inputSchema"), Map.class) : Map.of();
                    if (!name.isBlank()) {
                        tools.add(new McpToolDescriptor(name, description, schema));
                    }
                }
            }
            return tools;
        });
    }

    @Override
    @SuppressWarnings("unchecked")
    public CompletableFuture<McpToolResult> callTool(String toolName, Map<String, Object> arguments) {
        Map<String, Object> params = new HashMap<>();
        params.put("name", toolName);
        params.put("arguments", arguments == null ? Map.of() : arguments);
        return request("tools/call", params).thenApply(result -> {
            List<Map<String, Object>> content = new ArrayList<>();
            JsonNode contentNode = result.path("content");
            if (contentNode.isArray()) {
                for (JsonNode item : contentNode) {
                    content.add(objectMapper.convertValue(item, Map.class));
                }
            }
            return new McpToolResult(content, result.path("isError").asBoolean(false));
        });
    }

    private CompletableFuture<JsonNode> request(String method, Map<String, Object> params) {
        try {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("jsonrpc", "2.0");
            node.put("id", nextId.getAndIncrement());
            node.put("method", method);
            node.set("params", objectMapper.valueToTree(params));
            return CompletableFuture.completedFuture(post(node).path("result"));
        } catch (Exception e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private void notify(String method, Map<String, Object> params) throws Exception {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("jsonrpc", "2.0");
        node.put("method", method);
        node.set("params", objectMapper.valueToTree(params));
        post(node);
    }

    private JsonNode post(JsonNode body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(endpoint)
                .timeout(Duration.ofMillis(callTimeoutMs))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8));
        headers.forEach(builder::header);
        HttpResponse<String> response = httpClient.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("MCP HTTP " + response.statusCode() + ": " + response.body());
        }
        String text = response.body() == null ? "" : response.body().trim();
        if (text.isEmpty()) {
            return objectMapper.createObjectNode();
        }
        if (text.startsWith("{")) {
            JsonNode node = objectMapper.readTree(text);
            if (node.has("error") && !node.get("error").isNull()) {
                throw new IllegalStateException("MCP error: " + node.path("error").toString());
            }
            return node;
        }
        // SSE 响应：取最后一条 data JSON
        JsonNode last = null;
        for (String line : text.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("data:")) {
                String data = trimmed.substring(5).trim();
                if (data.startsWith("{")) {
                    last = objectMapper.readTree(data);
                }
            }
        }
        if (last != null && last.has("error") && !last.get("error").isNull()) {
            throw new IllegalStateException("MCP error: " + last.path("error").toString());
        }
        return last != null ? last : objectMapper.createObjectNode();
    }

    public String transport() {
        return transport;
    }
}
