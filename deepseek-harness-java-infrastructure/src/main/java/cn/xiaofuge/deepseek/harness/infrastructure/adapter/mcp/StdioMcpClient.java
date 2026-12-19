package cn.xiaofuge.deepseek.harness.infrastructure.adapter.mcp;

import cn.xiaofuge.deepseek.harness.domain.tool.mcp.IMcpClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * stdio MCP 客户端：newline 分隔 JSON-RPC 2.0（initialize / notifications/initialized / tools/list / tools/call）。
 */
public class StdioMcpClient implements IMcpClient {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String command;
    private final List<String> args;
    private final Map<String, String> env;
    private final String cwd;
    private final long callTimeoutMs;
    private final AtomicLong nextId = new AtomicLong(1);
    private final Map<Long, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();
    private volatile Process process;
    private volatile BufferedWriter writer;
    private volatile boolean connected;

    public StdioMcpClient(String command, List<String> args, Map<String, String> env,
                          String cwd, long callTimeoutMs) {
        this.command = command;
        this.args = args == null ? List.of() : List.copyOf(args);
        this.env = env == null ? Map.of() : Map.copyOf(env);
        this.cwd = cwd;
        this.callTimeoutMs = callTimeoutMs > 0 ? callTimeoutMs : 60_000L;
    }

    @Override
    public CompletableFuture<Void> connect() {
        try {
            List<String> cmd = new ArrayList<>();
            cmd.add(command);
            cmd.addAll(args);
            ProcessBuilder builder = new ProcessBuilder(cmd);
            builder.redirectErrorStream(false);
            if (cwd != null && !cwd.isBlank()) {
                builder.directory(new File(cwd));
            }
            builder.environment().putAll(env);
            process = builder.start();
            writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            Thread readerThread = new Thread(this::readLoop, "mcp-stdio-reader-" + command);
            readerThread.setDaemon(true);
            readerThread.start();

            request("initialize", Map.of(
                    "protocolVersion", "2024-11-05",
                    "capabilities", Map.of(),
                    "clientInfo", Map.of("name", "deepseek-harness-zero", "version", "0.1.0")))
                    .get(30, TimeUnit.SECONDS);
            notify("notifications/initialized", Map.of());
            connected = true;
            return CompletableFuture.completedFuture(null);
        } catch (Exception e) {
            closeQuietly();
            return CompletableFuture.failedFuture(e);
        }
    }

    @Override
    public CompletableFuture<Void> disconnect() {
        closeQuietly();
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public boolean isConnected() {
        return connected && process != null && process.isAlive();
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
        long id = nextId.getAndIncrement();
        CompletableFuture<JsonNode> future = new CompletableFuture<>();
        pending.put(id, future);
        try {
            ObjectNode request = objectMapper.createObjectNode();
            request.put("jsonrpc", "2.0");
            request.put("id", id);
            request.put("method", method);
            request.set("params", objectMapper.valueToTree(params));
            sendLine(request);
        } catch (Exception e) {
            pending.remove(id);
            future.completeExceptionally(e);
        }
        return future.orTimeout(callTimeoutMs, TimeUnit.MILLISECONDS);
    }

    private void notify(String method, Map<String, Object> params) throws Exception {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("jsonrpc", "2.0");
        node.put("method", method);
        node.set("params", objectMapper.valueToTree(params));
        sendLine(node);
    }

    private void sendLine(JsonNode node) throws Exception {
        if (writer == null) {
            throw new IllegalStateException("MCP 尚未连接");
        }
        synchronized (writer) {
            writer.write(objectMapper.writeValueAsString(node));
            writer.write('\n');
            writer.flush();
        }
    }

    private void readLoop() {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.charAt(0) != '{') {
                    continue;
                }
                try {
                    JsonNode node = objectMapper.readTree(line);
                    JsonNode idNode = node.get("id");
                    if (idNode == null || !idNode.canConvertToLong()) {
                        continue;
                    }
                    CompletableFuture<JsonNode> future = pending.remove(idNode.asLong());
                    if (future == null) {
                        continue;
                    }
                    if (node.has("error") && !node.get("error").isNull()) {
                        future.completeExceptionally(new IllegalStateException(
                                "MCP error: " + node.path("error").path("message").asText(node.get("error").toString())));
                    } else {
                        future.complete(node.path("result"));
                    }
                } catch (Exception ignored) {
                    // stdout 里可能混有日志行，忽略非合法 JSON
                }
            }
        } catch (Exception ignored) {
        } finally {
            connected = false;
            pending.values().forEach(f -> f.completeExceptionally(new IllegalStateException("MCP 连接已关闭")));
            pending.clear();
        }
    }

    private void closeQuietly() {
        connected = false;
        Process current = process;
        if (current != null && current.isAlive()) {
            current.descendants().forEach(ProcessHandle::destroyForcibly);
            current.destroyForcibly();
        }
        pending.values().forEach(f -> f.completeExceptionally(new IllegalStateException("MCP 已断开")));
        pending.clear();
    }
}
