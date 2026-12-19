package cn.xiaofuge.deepseek.harness.domain.tool.mcp;

import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpBootstrapTest {

    @Test
    void connectsRegistersPrefixedToolAndDisconnectsCleanly() {
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        FakeMcpClient client = new FakeMcpClient();
        McpBootstrap bootstrap = new McpBootstrap(registry, config -> client);
        McpServerConfig config = McpServerConfig.stdio("demo", "python3", List.of("server.py"));

        int count = bootstrap.connectAndRegister(config);

        assertEquals(1, count);
        assertTrue(bootstrap.isConnected("demo"));
        assertTrue(registry.lookup("mcp__demo__echo_text").isPresent());
        var result = registry.lookup("mcp__demo__echo_text").orElseThrow()
                .execute(Map.of("text", "hello"));
        assertFalse(result.error());
        assertTrue(result.content().get(0).toString().contains("hello"));

        assertTrue(bootstrap.disconnectServer("demo"));
        assertFalse(bootstrap.isConnected("demo"));
        assertTrue(registry.lookup("mcp__demo__echo_text").isEmpty());
    }

    private static final class FakeMcpClient implements IMcpClient {
        private boolean connected;

        @Override public CompletableFuture<Void> connect() { connected = true; return CompletableFuture.completedFuture(null); }

        @Override public CompletableFuture<Void> disconnect() { connected = false; return CompletableFuture.completedFuture(null); }

        @Override public boolean isConnected() { return connected; }

        @Override
        public CompletableFuture<List<McpToolDescriptor>> listTools() {
            return CompletableFuture.completedFuture(List.of(
                    new McpToolDescriptor("echo_text", "echo", Map.of("type", "object"))));
        }

        @Override
        public CompletableFuture<McpToolResult> callTool(String toolName, Map<String, Object> arguments) {
            return CompletableFuture.completedFuture(new McpToolResult(
                    List.of(Map.of("type", "text", "text", "mcp-echo: " + arguments.get("text"))), false));
        }
    }
}
