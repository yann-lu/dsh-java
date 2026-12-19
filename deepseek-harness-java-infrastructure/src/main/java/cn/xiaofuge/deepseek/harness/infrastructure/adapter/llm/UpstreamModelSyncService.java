package cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm;

import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelProtocol;
import cn.xiaofuge.deepseek.harness.domain.channel.service.OpenAiCompatibleUriResolver;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 上游模型发现服务。
 * <p>
 * 按渠道协议分派模型列表接口：
 * <ul>
 *   <li>{@code openai} → {@code GET {base}/models}，解析 {@code data[].id}；</li>
 *   <li>{@code anthropic} → {@code GET {base}/models}，携带 x-api-key + anthropic-version；</li>
 *   <li>{@code ollama} → {@code GET {base}/api/tags}，解析 {@code models[].name}。</li>
 * </ul>
 * 失败时直接抛错由调用方提示，绝不返回空列表假装成功。
 *
 * @author luyan
 */
@Service
public class UpstreamModelSyncService {

    private static final Logger log = LoggerFactory.getLogger(UpstreamModelSyncService.class);
    private static final String ANTHROPIC_VERSION = "2023-06-01";

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public UpstreamModelSyncService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    /**
     * 从上游渠道同步可用模型列表。
     *
     * @param baseUrl  渠道基础地址
     * @param apiKey   API Key（可为空，本地渠道无需鉴权）
     * @param protocol 渠道协议编码（openai / anthropic / ollama），空值按 openai 处理
     * @return 已排序的模型编码列表
     */
    public List<String> syncModels(String baseUrl, String apiKey, String protocol) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("baseUrl 不能为空");
        }
        ChannelProtocol resolved = ChannelProtocol.fromCode(protocol);
        return switch (resolved) {
            case OLLAMA -> fetchModels(baseUrl, apiKey, resolved, true);
            case ANTHROPIC, OPENAI -> fetchModels(baseUrl, apiKey, resolved, false);
        };
    }

    private List<String> fetchModels(String baseUrl, String apiKey, ChannelProtocol protocol, boolean ollama) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(ollama ? ollamaTagsUri(baseUrl) : OpenAiCompatibleUriResolver.resolveModelsUri(baseUrl.trim()))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json")
                .GET();
        if (apiKey != null && !apiKey.isBlank()) {
            if (protocol == ChannelProtocol.ANTHROPIC) {
                builder.header("x-api-key", apiKey)
                        .header("anthropic-version", ANTHROPIC_VERSION);
            } else {
                builder.header("Authorization", "Bearer " + apiKey);
            }
        }
        try {
            HttpResponse<String> response = httpClient.send(
                    builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("上游返回 HTTP " + response.statusCode()
                        + ": " + extractError(response.body()));
            }
            JsonNode root = objectMapper.readTree(response.body());
            List<String> models = ollama ? parseOllamaTags(root) : parseOpenAiModels(root);
            return models.stream().sorted().toList();
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            String reason = e.getMessage() != null && !e.getMessage().isBlank()
                    ? e.getMessage()
                    : e.getClass().getSimpleName();
            log.warn("[ModelDiscover] 请求上游失败 baseUrl={} protocol={}: {}",
                    baseUrl, protocol.code(), reason);
            throw new IllegalStateException("无法连接到上游服务：" + reason, e);
        }
    }

    private static URI ollamaTagsUri(String baseUrl) {
        String normalized = baseUrl.trim();
        if (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.endsWith("/api/tags")) {
            return URI.create(normalized);
        }
        if (normalized.endsWith("/v1")) {
            normalized = normalized.substring(0, normalized.length() - 3);
        }
        return URI.create(normalized + "/api/tags");
    }

    private static List<String> parseOpenAiModels(JsonNode root) {
        List<String> models = new ArrayList<>();
        JsonNode data = root.path("data");
        if (data.isArray()) {
            for (JsonNode item : data) {
                String id = item.path("id").asText(null);
                if (id != null && !id.isBlank()) {
                    models.add(id);
                }
            }
        }
        return models;
    }

    private static List<String> parseOllamaTags(JsonNode root) {
        List<String> models = new ArrayList<>();
        JsonNode list = root.path("models");
        if (list.isArray()) {
            for (JsonNode item : list) {
                String name = item.path("name").asText(null);
                if (name != null && !name.isBlank()) {
                    models.add(name);
                }
            }
        }
        return models;
    }

    private String extractError(String body) {
        if (body == null || body.isBlank()) {
            return "(empty body)";
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode error = root.path("error");
            if (error.isTextual()) {
                return error.asText();
            }
            if (error.has("message")) {
                return error.path("message").asText();
            }
        } catch (Exception ignored) {
            // 非 JSON 错误体，直接截断返回
        }
        return body.length() > 300 ? body.substring(0, 300) : body;
    }
}
