package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.infrastructure.config.AuthSettings;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agent Card 对外能力自描述（第 16 站）。
 * <pre>
 * GET /.well-known/dsh-agent-card   DSH 数字人互发现卡片
 * GET /.well-known/agent-card.json  A2A 标准 Agent Card
 * GET /.well-known/agent.json       旧版 A2A 兼容路径
 * </pre>
 */
@RestController
public class AgentCardController {

    private final String displayName;
    private final String avatarUrl;
    private final String purpose;
    private final List<String> roleTags;
    private final List<String> tools;
    private final String approvalPolicy;
    private final int maxConcurrentTasks;
    private final boolean authEnabled;

    public AgentCardController(
            @Value("${harness.agent-card.display-name:本地助手}") String displayName,
            @Value("${harness.agent-card.avatar-url:}") String avatarUrl,
            @Value("${harness.agent-card.purpose:通用智能体服务，可承担开发、分析与文档任务}") String purpose,
            @Value("${harness.agent-card.role-tags:general}") List<String> roleTags,
            @Value("${harness.agent-card.tools:fs.read,web.search}") List<String> tools,
            @Value("${harness.agent-card.approval-policy:WRITE_REQUIRES_APPROVAL}") String approvalPolicy,
            @Value("${harness.agent-card.max-concurrent-tasks:1}") int maxConcurrentTasks,
            AuthSettings authSettings) {
        this.displayName = displayName;
        this.avatarUrl = avatarUrl;
        this.purpose = purpose;
        this.roleTags = roleTags == null ? List.of("general") : roleTags;
        this.tools = tools == null ? List.of() : tools;
        this.approvalPolicy = approvalPolicy;
        this.maxConcurrentTasks = maxConcurrentTasks;
        this.authEnabled = authSettings.getApiKeys().stream().anyMatch(k -> k != null && !k.isBlank());
    }

    @GetMapping("/.well-known/dsh-agent-card")
    public Map<String, Object> agentCard() {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("schemaVersion", "1.0");
        card.put("digitalHumanId", "local");
        card.put("displayName", displayName);
        if (avatarUrl != null && !avatarUrl.isBlank()) {
            card.put("avatarUrl", avatarUrl);
        }
        card.put("purpose", purpose);
        card.put("roleTags", roleTags);
        card.put("capabilities", List.of(Map.of(
                "name", "agent-task",
                "description", purpose,
                "input", "objective",
                "output", "report")));
        card.put("tools", tools);
        card.put("approvalPolicy", approvalPolicy);
        card.put("maxConcurrentTasks", maxConcurrentTasks);
        card.put("protocol", "dsh.v1");
        card.put("endpoints", Map.of(
                "stream", "/api/agent/stream",
                "approvals", "/api/harness/approvals"));
        return card;
    }

    @GetMapping("/.well-known/agent-card.json")
    public Map<String, Object> a2aAgentCard(HttpServletRequest request) {
        return buildA2aCard(request);
    }

    @GetMapping("/.well-known/agent.json")
    public Map<String, Object> a2aAgentCardLegacy(HttpServletRequest request) {
        return buildA2aCard(request);
    }

    private Map<String, Object> buildA2aCard(HttpServletRequest request) {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("name", displayName);
        card.put("description", purpose);
        card.put("url", serviceBaseUrl(request) + "/a2a");
        card.put("preferredTransport", "JSONRPC");
        card.put("protocolVersion", "0.3.0");
        card.put("version", "0.1.0");
        if (avatarUrl != null && !avatarUrl.isBlank()) {
            card.put("iconUrl", avatarUrl);
        }
        card.put("capabilities", Map.of(
                "streaming", true,
                "pushNotifications", false,
                "stateTransitionHistory", false));
        card.put("defaultInputModes", List.of("text/plain"));
        card.put("defaultOutputModes", List.of("text/plain"));
        Map<String, Object> skill = new LinkedHashMap<>();
        skill.put("id", "agent-task");
        skill.put("name", displayName);
        skill.put("description", purpose);
        List<String> tags = new ArrayList<>(roleTags);
        if (tags.isEmpty()) {
            tags.add("general");
        }
        skill.put("tags", tags);
        card.put("skills", List.of(skill));
        if (authEnabled) {
            card.put("securitySchemes", Map.of("bearer", Map.of("type", "http", "scheme", "bearer")));
            card.put("security", List.of(Map.of("bearer", List.of())));
        }
        return card;
    }

    private String serviceBaseUrl(HttpServletRequest request) {
        String scheme = request.getScheme() == null ? "http" : request.getScheme();
        String host = request.getServerName();
        int port = request.getServerPort();
        boolean defaultPort = ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        StringBuilder builder = new StringBuilder(scheme).append("://").append(host);
        if (!defaultPort && port > 0) {
            builder.append(':').append(port);
        }
        return builder.toString();
    }
}
