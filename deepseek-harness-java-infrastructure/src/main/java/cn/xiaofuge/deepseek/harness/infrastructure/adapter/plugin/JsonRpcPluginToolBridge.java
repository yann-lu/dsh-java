package cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Node sidecar 工具桥：stdin/stdout 换行分隔 JSON-RPC 2.0。
 * <p>只允许执行插件目录内的 .js/.mjs/.cjs 入口，不拼接 shell 命令。</p>
 */
public class JsonRpcPluginToolBridge {

    public record NodeToolDef(String name, String description, Map<String, Object> inputSchema) {
        public NodeToolDef {
            inputSchema = inputSchema == null ? Map.of("type", "object") : inputSchema;
        }
    }

    public record NodeCallResult(String text, boolean isError) {
    }

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Map<Long, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();
    private final AtomicLong nextId = new AtomicLong(1);
    private final long timeoutMs = 60_000L;
    private volatile Process process;
    private volatile BufferedWriter writer;
    private volatile boolean alive;

    public void start(Path pluginDir, String entrypoint) {
        if (pluginDir == null || !Files.isDirectory(pluginDir)) {
            throw new IllegalArgumentException("Node 插件目录不存在: " + pluginDir);
        }
        if (entrypoint == null || entrypoint.isBlank()) {
            throw new IllegalArgumentException("Node 插件 entrypoint 不能为空");
        }
        Path normalizedDir = pluginDir.toAbsolutePath().normalize();
        String entry = entrypoint.trim();
        if (!(entry.endsWith(".js") || entry.endsWith(".mjs") || entry.endsWith(".cjs"))) {
            throw new IllegalArgumentException("Node 入口必须是 .js/.mjs/.cjs: " + entry);
        }
        Path script = normalizedDir.resolve(entry).normalize();
        if (!script.startsWith(normalizedDir)) {
            throw new IllegalArgumentException("Node 入口越界: " + entry);
        }
        if (!Files.isRegularFile(script)) {
            throw new IllegalArgumentException("Node 入口文件不存在: " + script);
        }
        try {
            ProcessBuilder builder = new ProcessBuilder("node", script.toString());
            builder.directory(normalizedDir.toFile());
            builder.redirectErrorStream(false);
            process = builder.start();
            writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            Thread reader = new Thread(() -> readLoop(process), "node-plugin-reader-" + normalizedDir.getFileName());
            reader.setDaemon(true);
            reader.start();
            alive = true;
            request("initialize", Map.of(
                    "protocolVersion", "1.0",
                    "clientInfo", Map.of("name", "deepseek-harness-zero", "version", "0.1.0")))
                    .get(30, TimeUnit.SECONDS);
            notify("notifications/initialized", Map.of());
        } catch (RuntimeException e) {
            close();
            throw e;
        } catch (Exception e) {
            close();
            throw new IllegalStateException("启动 Node 插件失败: " + e.getMessage(), e);
        }
    }

    public List<NodeToolDef> listTools() {
        try {
            JsonNode result = request("tools/list", Map.of()).get(timeoutMs, TimeUnit.MILLISECONDS);
            List<NodeToolDef> tools = new ArrayList<>();
            JsonNode toolsNode = result.path("tools");
            if (toolsNode.isArray()) {
                for (JsonNode node : toolsNode) {
                    String name = node.path("name").asText();
                    if (name.isBlank()) {
                        continue;
                    }
                    String description = node.path("description").asText("");
                    Map<String, Object> schema = node.has("inputSchema")
                            ? objectMapper.convertValue(node.path("inputSchema"), Map.class) : Map.of();
                    tools.add(new NodeToolDef(name, description, schema));
                }
            }
            return tools;
        } catch (Exception e) {
            throw new IllegalStateException("获取 Node 插件工具列表失败: " + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    public NodeCallResult callTool(String toolName, Map<String, Object> arguments) {
        try {
            JsonNode result = request("tools/call", Map.of(
                    "name", toolName,
                    "arguments", arguments == null ? Map.of() : arguments))
                    .get(timeoutMs, TimeUnit.MILLISECONDS);
            StringBuilder text = new StringBuilder();
            JsonNode content = result.path("content");
            if (content.isArray()) {
                for (JsonNode item : content) {
                    String value = item.path("text").asText("");
                    if (!value.isBlank()) {
                        if (text.length() > 0) {
                            text.append('\n');
                        }
                        text.append(value);
                    }
                }
            } else if (result.isTextual()) {
                text.append(result.asText());
            } else if (!result.isMissingNode() && !result.isNull()) {
                text.append(result.toString());
            }
            boolean isError = result.path("isError").asBoolean(false);
            return new NodeCallResult(text.toString(), isError);
        } catch (Exception e) {
            return new NodeCallResult("Node 插件调用失败: " + e.getMessage(), true);
        }
    }

    public void close() {
        alive = false;
        Process current = process;
        if (current != null && current.isAlive()) {
            current.descendants().forEach(ProcessHandle::destroyForcibly);
            current.destroyForcibly();
        }
        pending.values().forEach(f -> f.completeExceptionally(new IllegalStateException("Node 插件已停止")));
        pending.clear();
    }

    public boolean isAlive() {
        return alive && process != null && process.isAlive();
    }

    private CompletableFuture<JsonNode> request(String method, Map<String, Object> params) {
        long id = nextId.getAndIncrement();
        CompletableFuture<JsonNode> future = new CompletableFuture<>();
        pending.put(id, future);
        try {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("jsonrpc", "2.0");
            node.put("id", id);
            node.put("method", method);
            node.set("params", objectMapper.valueToTree(params));
            send(node);
        } catch (Exception e) {
            pending.remove(id);
            future.completeExceptionally(e);
        }
        return future.orTimeout(timeoutMs, TimeUnit.MILLISECONDS);
    }

    private void notify(String method, Map<String, Object> params) throws Exception {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("jsonrpc", "2.0");
        node.put("method", method);
        node.set("params", objectMapper.valueToTree(params));
        send(node);
    }

    private void send(JsonNode node) throws Exception {
        synchronized (writer) {
            writer.write(objectMapper.writeValueAsString(node));
            writer.write('\n');
            writer.flush();
        }
    }

    private void readLoop(Process started) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(started.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.charAt(0) != '{') {
                    continue;
                }
                try {
                    JsonNode node = objectMapper.readTree(line);
                    if (!node.has("id") || !node.get("id").canConvertToLong()) {
                        continue;
                    }
                    CompletableFuture<JsonNode> future = pending.remove(node.get("id").asLong());
                    if (future == null) {
                        continue;
                    }
                    if (node.has("error") && !node.get("error").isNull()) {
                        future.completeExceptionally(new IllegalStateException(
                                "Node 插件错误: " + node.path("error").path("message").asText(node.get("error").toString())));
                    } else {
                        future.complete(node.path("result"));
                    }
                } catch (Exception ignored) {
                    // stdout 中的日志行忽略
                }
            }
        } catch (Exception ignored) {
        } finally {
            alive = false;
            pending.values().forEach(f -> f.completeExceptionally(new IllegalStateException("Node 插件进程已退出")));
            pending.clear();
        }
    }
}
