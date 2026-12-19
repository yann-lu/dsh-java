package cn.xiaofuge.deepseek.harness.infrastructure.digitalhuman;

import cn.xiaofuge.deepseek.harness.domain.agent.service.run.RuntimeApprovalBroker;
import cn.xiaofuge.deepseek.harness.domain.tool.service.RuntimeApprovalGate.ApprovalRequest;
import cn.xiaofuge.deepseek.harness.domain.tool.service.RuntimeApprovalGate.Verdict;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 跨实例审批聚合网关：本地 RuntimeApprovalBroker + 远端数字人端点待决审批。
 * <p>合并结果按 approvalId 去重；裁决优先本地，本地没有则转发到来源远端端点。</p>
 */
@Service
public class AggregatingRuntimeApprovalGateway {

    private static final Logger log = LoggerFactory.getLogger(AggregatingRuntimeApprovalGateway.class);

    private final RuntimeApprovalBroker local;
    private final DigitalHumanService digitalHumanService;
    private final RemoteEndpointCredentialRegistry credentials;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ConcurrentHashMap<String, RemoteTarget> originByApproval = new ConcurrentHashMap<>();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();

    private record RemoteTarget(String baseUrl, String token) {
    }

    public AggregatingRuntimeApprovalGateway(RuntimeApprovalBroker local,
                                             DigitalHumanService digitalHumanService,
                                             RemoteEndpointCredentialRegistry credentials) {
        this.local = local;
        this.digitalHumanService = digitalHumanService;
        this.credentials = credentials;
    }

    public Verdict requestApproval(ApprovalRequest request) {
        return local.requestApproval(request);
    }

    public boolean resolve(String approvalId, Verdict verdict) {
        if (local.resolve(approvalId, verdict)) {
            return true;
        }
        RemoteTarget target = originByApproval.get(approvalId);
        if (target == null) {
            // 远端待办可能还没刷新过，刷新一次再找来源
            listPending();
            target = originByApproval.get(approvalId);
        }
        return target != null && forwardResolve(target, approvalId, verdict);
    }

    public int resolveSession(String sessionId, Verdict verdict) {
        int resolved = local.resolveSession(sessionId, verdict);
        for (Map.Entry<String, RemoteTarget> entry : new ArrayList<>(originByApproval.entrySet())) {
            if (sessionId != null && entry.getKey().contains(sessionId)) {
                if (forwardResolve(entry.getValue(), entry.getKey(), verdict)) {
                    resolved++;
                }
            }
        }
        return resolved;
    }

    public List<RuntimeApprovalBroker.PendingApprovalView> listPending() {
        List<RuntimeApprovalBroker.PendingApprovalView> merged = new ArrayList<>(local.listPending());
        for (RemoteTarget target : remoteTargets()) {
            for (RuntimeApprovalBroker.PendingApprovalView item : fetchRemotePending(target)) {
                boolean duplicated = merged.stream().anyMatch(x -> x.approvalId().equals(item.approvalId()));
                if (!duplicated) {
                    originByApproval.put(item.approvalId(), target);
                    merged.add(item);
                }
            }
        }
        return merged.stream().sorted((a, b) -> a.createdAt().compareTo(b.createdAt())).toList();
    }

    public int pendingCount() {
        return listPending().size();
    }

    private List<RemoteTarget> remoteTargets() {
        List<RemoteTarget> targets = new ArrayList<>();
        for (Map<String, Object> human : digitalHumanService.list()) {
            Object endpointObj = human.get("endpoint");
            if (!(endpointObj instanceof Map<?, ?> endpoint)) {
                continue;
            }
            String baseUrl = endpoint.get("baseUrl") instanceof String s ? s : null;
            String type = endpoint.get("type") instanceof String s ? s : "";
            if (baseUrl == null || baseUrl.isBlank()
                    || "local-dsh".equalsIgnoreCase(type) || "local".equalsIgnoreCase(type)) {
                continue;
            }
            String humanId = String.valueOf(human.get("id"));
            targets.add(new RemoteTarget(baseUrl.replaceAll("/+$", ""), credentials.tokenFor(humanId)));
        }
        return targets;
    }

    private List<RuntimeApprovalBroker.PendingApprovalView> fetchRemotePending(RemoteTarget target) {
        List<RuntimeApprovalBroker.PendingApprovalView> result = new ArrayList<>();
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(target.baseUrl() + "/api/harness/approvals/pending"))
                    .timeout(Duration.ofSeconds(3)).GET();
            if (target.token() != null) {
                builder.header("Authorization", "Bearer " + target.token());
            }
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return result;
            }
            JsonNode root = objectMapper.readTree(response.body());
            if (!"00000".equals(root.path("code").asText())) {
                return result;
            }
            for (JsonNode node : root.path("data")) {
                String approvalId = node.path("approvalId").asText();
                if (approvalId.isBlank()) {
                    continue;
                }
                Map<String, Object> arguments = node.path("arguments").isObject()
                        ? objectMapper.convertValue(node.path("arguments"), Map.class) : Map.of();
                result.add(new RuntimeApprovalBroker.PendingApprovalView(
                        approvalId,
                        node.path("sessionId").asText(""),
                        node.path("toolName").asText(""),
                        node.path("displayCommand").asText(""),
                        arguments,
                        node.path("createdAt").asText("")));
            }
        } catch (Exception e) {
            log.debug("[approval] 远端待决审批获取失败 base={}：{}", target.baseUrl(), e.getMessage());
        }
        return result;
    }

    private boolean forwardResolve(RemoteTarget target, String approvalId, Verdict verdict) {
        try {
            String payload = objectMapper.writeValueAsString(Map.of("verdict", verdict.name()));
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(target.baseUrl() + "/api/harness/approvals/"
                            + approvalId + "/resolve"))
                    .timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload));
            if (target.token() != null) {
                builder.header("Authorization", "Bearer " + target.token());
            }
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return false;
            }
            JsonNode root = objectMapper.readTree(response.body());
            boolean ok = "00000".equals(root.path("code").asText());
            if (ok) {
                originByApproval.remove(approvalId);
            }
            return ok;
        } catch (Exception e) {
            log.warn("[approval] 远端裁决转发失败 base={} approval={}：{}",
                    target.baseUrl(), approvalId, e.getMessage());
            return false;
        }
    }
}
