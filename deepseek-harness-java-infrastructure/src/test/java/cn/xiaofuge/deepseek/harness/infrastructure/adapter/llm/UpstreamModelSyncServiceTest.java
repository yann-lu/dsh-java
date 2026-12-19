package cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpstreamModelSyncServiceTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void discoversOpenAiCompatibleModelsAndSorts() throws IOException {
        String baseUrl = startServer("/v1/models", 200,
                "{\"object\":\"list\",\"data\":[{\"id\":\"qwen-max\"},{\"id\":\"qwen-plus\"}]}");

        List<String> models = service().syncModels(baseUrl, "key", "openai");

        assertEquals(List.of("qwen-max", "qwen-plus"), models);
    }

    @Test
    void discoversOllamaTagsFromBaseUrlWithOrWithoutV1() throws IOException {
        String baseUrl = startServer("/api/tags", 200,
                "{\"models\":[{\"name\":\"qwen3:8b\"},{\"name\":\"llama3.1:8b\"}]}");

        List<String> models = service().syncModels(baseUrl + "/v1", null, "ollama");

        assertEquals(List.of("llama3.1:8b", "qwen3:8b"), models);
    }

    @Test
    void propagatesErrorResponseWithoutReturningEmptySuccess() throws IOException {
        String baseUrl = startServer("/v1/models", 500, "{\"error\":{\"message\":\"boom\"}}");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> service().syncModels(baseUrl, "key", "openai"));

        assertTrue(error.getMessage().contains("500"));
        assertTrue(error.getMessage().contains("boom"));
    }

    @Test
    void rejectsBlankBaseUrl() {
        assertThrows(IllegalArgumentException.class,
                () -> service().syncModels(" ", "key", "openai"));
    }

    private UpstreamModelSyncService service() {
        return new UpstreamModelSyncService(new ObjectMapper());
    }

    private String startServer(String path, int status, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(path, exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }
}
