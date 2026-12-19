package cn.xiaofuge.deepseek.harness.infrastructure.digitalhuman;

import cn.xiaofuge.deepseek.harness.infrastructure.dao.po.DigitalHumanEndpointPO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 数字人服务：身份 + 端点管理、Agent Card 探测、健康检查（内存存储，凭据只存引用/内存表）。
 */
@Service
public class DigitalHumanService {

    private final Map<String, DigitalHumanEntity> humans = new ConcurrentHashMap<>();
    private final IDigitalHumanEndpointDao endpointDao;
    private final RemoteEndpointCredentialRegistry credentials;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();

    public DigitalHumanService(IDigitalHumanEndpointDao endpointDao,
                               RemoteEndpointCredentialRegistry credentials) {
        this.endpointDao = endpointDao;
        this.credentials = credentials;
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (DigitalHumanEntity human : humans.values()) {
            result.add(toView(human));
        }
        result.sort((a, b) -> String.valueOf(a.get("displayName")).compareTo(String.valueOf(b.get("displayName"))));
        return result;
    }

    public Map<String, Object> get(String id) {
        DigitalHumanEntity human = humans.get(id);
        if (human == null) {
            throw new IllegalArgumentException("数字人不存在: " + id);
        }
        return toView(human);
    }

    public Map<String, Object> create(Map<String, Object> body) {
        if (body == null) {
            throw new IllegalArgumentException("请求不能为空");
        }
        String displayName = text(body.get("displayName"));
        if (displayName == null) {
            throw new IllegalArgumentException("displayName 不能为空");
        }
        String id = "dh_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Instant now = Instant.now();
        DigitalHumanEntity entity = new DigitalHumanEntity(
                id,
                displayName,
                text(body.get("avatarRef")),
                text(body.get("purpose")) == null ? displayName : text(body.get("purpose")),
                tags(body.get("roleTags")),
                text(body.get("themeColor")),
                text(body.get("approvalPolicy")) == null ? "WRITE_REQUIRES_APPROVAL" : text(body.get("approvalPolicy")),
                intValue(body.get("concurrencyLimit"), intValue(body.get("maxConcurrentTasks"), 1)),
                text(body.get("projectPath")),
                now, now);
        humans.put(id, entity);
        upsertEndpoint(id, body.get("endpoint"), body.get("endpointType"), body.get("baseUrl"),
                body.get("credentialRef"), body.get("token"), null);
        return toView(entity);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> update(String id, Map<String, Object> body) {
        DigitalHumanEntity existing = humans.get(id);
        if (existing == null) {
            throw new IllegalArgumentException("数字人不存在: " + id);
        }
        Map<String, Object> merged = body == null ? Map.of() : body;
        DigitalHumanEntity updated = new DigitalHumanEntity(
                id,
                merged.get("displayName") != null ? text(merged.get("displayName")) : existing.displayName(),
                merged.get("avatarRef") != null ? text(merged.get("avatarRef")) : existing.avatarRef(),
                merged.get("purpose") != null ? text(merged.get("purpose")) : existing.purpose(),
                merged.get("roleTags") != null ? tags(merged.get("roleTags")) : existing.roleTags(),
                merged.get("themeColor") != null ? text(merged.get("themeColor")) : existing.themeColor(),
                merged.get("approvalPolicy") != null ? text(merged.get("approvalPolicy")) : existing.approvalPolicy(),
                merged.get("concurrencyLimit") != null
                        ? intValue(merged.get("concurrencyLimit"), existing.concurrencyLimit())
                        : existing.concurrencyLimit(),
                merged.get("projectPath") != null ? text(merged.get("projectPath")) : existing.projectPath(),
                existing.createdAt(), Instant.now());
        humans.put(id, updated);
        if (merged.containsKey("endpoint") || merged.containsKey("baseUrl") || merged.containsKey("endpointType")) {
            Object endpointObj = merged.get("endpoint");
            Map<String, Object> endpoint = endpointObj instanceof Map<?, ?> raw
                    ? (Map<String, Object>) raw : Map.of();
            upsertEndpoint(id, endpointObj, merged.get("endpointType"), merged.get("baseUrl"),
                    merged.get("credentialRef"), merged.get("token"), null);
        }
        return toView(updated);
    }

    public void delete(String id) {
        humans.remove(id);
        endpointDao.deleteByHumanId(id);
        credentials.forget(id);
    }

    public Map<String, Object> discover(Map<String, Object> body) {
        String baseUrl = body == null ? null : text(body.get("baseUrl"));
        String token = body == null ? null : text(body.get("token"));
        String endpointType = body == null ? null : text(body.get("endpointType"));
        Map<String, Object> result = new LinkedHashMap<>();
        if (baseUrl == null) {
            result.put("reachable", false);
            result.put("error", Map.of("kind", "network", "message", "请填写服务地址"));
            return result;
        }
        String normalized = baseUrl.replaceAll("/+$", "");
        String[] paths = "a2a".equalsIgnoreCase(endpointType)
                ? new String[]{"/.well-known/agent-card.json"}
                : new String[]{"/.well-known/dsh-agent-card", "/.well-known/agent-card.json"};
        long startedAt = System.currentTimeMillis();
        for (String path : paths) {
            try {
                HttpRequest.Builder builder = HttpRequest.newBuilder()
                        .uri(URI.create(normalized + path))
                        .timeout(Duration.ofSeconds(5))
                        .GET();
                if (token != null) {
                    builder.header("Authorization", "Bearer " + token.trim());
                }
                HttpResponse<String> response = httpClient.send(builder.build(),
                        HttpResponse.BodyHandlers.ofString());
                result.put("latencyMs", System.currentTimeMillis() - startedAt);
                if (response.statusCode() == 401 || response.statusCode() == 403) {
                    result.put("reachable", false);
                    result.put("error", Map.of("kind", "unauthorized", "message", "凭据无效或权限不足"));
                    return result;
                }
                if (response.statusCode() != 200) {
                    continue;
                }
                JsonNode card = objectMapper.readTree(response.body());
                Map<String, Object> suggested = new LinkedHashMap<>();
                suggested.put("displayName", card.path("displayName").asText(card.path("name").asText("远端数字人")));
                suggested.put("purpose", card.path("purpose").asText(card.path("description").asText("")));
                result.put("reachable", true);
                result.put("protocolVersion", card.path("protocol").asText(card.path("protocolVersion").asText("")));
                result.put("suggested", suggested);
                return result;
            } catch (Exception ignored) {
                // 尝试下一个发现路径
            }
        }
        result.put("latencyMs", System.currentTimeMillis() - startedAt);
        result.put("reachable", false);
        result.put("error", Map.of("kind", "not-found", "message", "未发现可用的 Agent Card 或连接失败"));
        return result;
    }

    public Map<String, Object> healthCheck(String id, String token) {
        Map<String, Object> view = get(id);
        @SuppressWarnings("unchecked")
        Map<String, Object> endpoint = (Map<String, Object>) view.get("endpoint");
        if (endpoint == null || endpoint.get("baseUrl") == null) {
            return Map.of("reachable", false, "message", "该数字人没有配置服务端点");
        }
        if (token != null && !token.isBlank()) {
            credentials.remember(id, token);
        }
        String baseUrl = String.valueOf(endpoint.get("baseUrl")).replaceAll("/+$", "");
        long startedAt = System.currentTimeMillis();
        try {
            HttpResponse<String> response = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/actuator/health"))
                            .timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            int latency = (int) (System.currentTimeMillis() - startedAt);
            endpointDao.save(new DigitalHumanEndpointPO(
                    String.valueOf(endpoint.get("id")), id, String.valueOf(endpoint.get("type")), baseUrl,
                    (String) endpoint.get("credentialRef"), latency, Instant.now()));
            return Map.of("reachable", response.statusCode() == 200, "statusCode", response.statusCode(),
                    "latencyMs", latency);
        } catch (Exception e) {
            return Map.of("reachable", false, "message", e.getMessage() == null
                    ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private void upsertEndpoint(String humanId, Object endpointObj, Object endpointType, Object baseUrl,
                                Object credentialRef, Object token, Integer latencyMs) {
        @SuppressWarnings("unchecked")
        Map<String, Object> endpoint = endpointObj instanceof Map<?, ?> raw
                ? (Map<String, Object>) raw : Map.of();
        String type = firstText(endpoint.get("type"), endpointType, "local-dsh");
        String url = firstText(endpoint.get("baseUrl"), baseUrl, null);
        String ref = firstText(endpoint.get("credentialRef"), credentialRef, null);
        if (url == null && ref == null && endpoint.isEmpty() && endpointType == null) {
            return;
        }
        String normalized = url == null ? null : url.trim().replaceAll("/+$", "");
        DigitalHumanEndpointPO existing = endpointDao.findByHumanId(humanId).orElse(null);
        endpointDao.save(new DigitalHumanEndpointPO(
                existing == null ? "ep_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10) : existing.id(),
                humanId, type, normalized, ref, latencyMs, Instant.now()));
        if (token instanceof String value && !value.isBlank()) {
            credentials.remember(humanId, value);
        }
    }

    private Map<String, Object> toView(DigitalHumanEntity human) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", human.id());
        view.put("displayName", human.displayName());
        view.put("avatarRef", human.avatarRef());
        view.put("purpose", human.purpose());
        view.put("roleTags", human.roleTags());
        view.put("themeColor", human.themeColor());
        view.put("approvalPolicy", human.approvalPolicy());
        view.put("concurrencyLimit", human.concurrencyLimit());
        view.put("projectPath", human.projectPath());
        view.put("createdAt", human.createdAt().toString());
        view.put("updatedAt", human.updatedAt().toString());
        DigitalHumanEndpointPO endpoint = endpointDao.findByHumanId(human.id()).orElse(null);
        if (endpoint != null) {
            Map<String, Object> ep = new LinkedHashMap<>();
            ep.put("id", endpoint.id());
            ep.put("type", endpoint.endpointType());
            ep.put("baseUrl", endpoint.baseUrl());
            ep.put("credentialRef", endpoint.credentialRef());
            ep.put("latencyMs", endpoint.latencyMs());
            ep.put("checkedAt", endpoint.checkedAt() == null ? null : endpoint.checkedAt().toString());
            view.put("endpoint", ep);
        } else {
            view.put("endpoint", null);
        }
        return view;
    }

    private static String firstText(Object primary, Object fallback, String defaultValue) {
        String value = primary instanceof String s && !s.isBlank() ? s.trim() : null;
        if (value == null && fallback instanceof String s && !s.isBlank()) {
            value = s.trim();
        }
        return value == null ? defaultValue : value;
    }

    private static String text(Object value) {
        return value instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    private static List<String> tags(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().filter(String.class::isInstance).map(String.class::cast)
                    .map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
        if (value instanceof String s && !s.isBlank()) {
            return List.of(s.trim().split("\\s*,\\s*"));
        }
        return List.of();
    }

    private static int intValue(Object value, int defaultValue) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return defaultValue;
    }
}
