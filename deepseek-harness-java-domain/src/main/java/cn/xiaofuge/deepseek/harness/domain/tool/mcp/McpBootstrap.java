package cn.xiaofuge.deepseek.harness.domain.tool.mcp;

import cn.xiaofuge.deepseek.harness.domain.tool.adapter.ToolRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * MCP 启动引导：连接配置的服务器并把工具注册进共享 ToolRegistry，失败记录错误但不阻断启动。
 */
public final class McpBootstrap {

    public interface McpClientFactory {
        IMcpClient create(McpServerConfig config);
    }

    private static final long DEFAULT_CALL_TIMEOUT_MS = 60_000L;

    private final ToolRegistry registry;
    private final McpClientFactory clientFactory;
    private final Map<String, IMcpClient> clients = new ConcurrentHashMap<>();
    private final Map<String, List<Runnable>> disposers = new ConcurrentHashMap<>();
    private final List<String> errors = new CopyOnWriteArrayList<>();

    public McpBootstrap(ToolRegistry registry, McpClientFactory clientFactory) {
        this.registry = registry;
        this.clientFactory = clientFactory;
    }

    public int connectAndRegister(McpServerConfig config) {
        if (clients.containsKey(config.name())) {
            disconnectServer(config.name());
        }
        IMcpClient client = clientFactory.create(config);
        try {
            client.connect().get(30, TimeUnit.SECONDS);
            List<IMcpClient.McpToolDescriptor> tools = client.listTools().get(30, TimeUnit.SECONDS);
            clients.put(config.name(), client);
            List<Runnable> serverDisposers = new ArrayList<>();
            for (IMcpClient.McpToolDescriptor tool : tools) {
                serverDisposers.add(registry.register(
                        new McpToolAdapter(config.name(), tool, client, DEFAULT_CALL_TIMEOUT_MS)));
            }
            disposers.put(config.name(), serverDisposers);
            return tools.size();
        } catch (Exception e) {
            errors.add(config.name() + ": " + e.getMessage());
            try {
                client.disconnect();
            } catch (Exception ignored) {
            }
            throw new IllegalStateException("连接 MCP 服务器失败 " + config.name() + ": " + e.getMessage(), e);
        }
    }

    public int connectAll(List<McpServerConfig> configs) {
        int total = 0;
        for (McpServerConfig config : configs == null ? List.<McpServerConfig>of() : configs) {
            try {
                total += connectAndRegister(config);
            } catch (RuntimeException ignored) {
                // 单个服务器失败不阻断其他服务器
            }
        }
        return total;
    }

    public boolean disconnectServer(String name) {
        List<Runnable> serverDisposers = disposers.remove(name);
        IMcpClient client = clients.remove(name);
        boolean removed = false;
        if (serverDisposers != null) {
            serverDisposers.forEach(Runnable::run);
            removed = true;
        }
        if (client != null) {
            try {
                client.disconnect();
            } catch (Exception ignored) {
            }
            removed = true;
        }
        return removed;
    }

    public boolean isConnected(String name) {
        return clients.containsKey(name);
    }

    public List<String> connectedServers() {
        return List.copyOf(clients.keySet());
    }

    public void disconnectAll() {
        for (String name : List.copyOf(clients.keySet())) {
            disconnectServer(name);
        }
    }

    public List<String> errors() {
        return List.copyOf(errors);
    }
}
