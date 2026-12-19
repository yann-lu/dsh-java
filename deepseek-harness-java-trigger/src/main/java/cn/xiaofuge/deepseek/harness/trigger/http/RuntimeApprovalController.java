package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.PendingApprovalDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.agent.service.run.RuntimeApprovalBroker;
import cn.xiaofuge.deepseek.harness.domain.tool.service.RuntimeApprovalGate.Verdict;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 运行期审批的两个 REST 端点。
 *
 * <pre>
 * GET  /api/harness/approvals/pending                  → 当前所有待决
 * POST /api/harness/approvals/{idOrSessionId}/resolve  → 提交裁决
 * </pre>
 *
 * <p><b>为什么 path 参数能同时接 approvalId 和 sessionId</b>：前端拿得到的是会话
 * （它一直在用那个 id），待决列表里才有 approvalId。先按 approvalId 找，找不到就当
 * 会话 id 批量裁决——这样「界面上点一下批准整个会话」和「精确批这一条」都能表达，
 * 而不用两套端点。</p>
 *
 * <p><b>body 兼容两种写法</b>：{@code {"verdict":"ALLOW_ONCE"}} 和
 * {@code {"decision":"allow-once"}}。验收脚本和前端历史写法不一致，
 * 在入口处归一化，好过让上层各自处理。</p>
 *
 * <p>简化说明：原版这里还有一层 API 门面 + 用例 + 策略树；审批是一次同步裁决，
 * 没有「流程」可言，直连 Broker 更不容易看错。</p>
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/approvals")
public class RuntimeApprovalController {

    private final cn.xiaofuge.deepseek.harness.infrastructure.digitalhuman.AggregatingRuntimeApprovalGateway gateway;

    public RuntimeApprovalController(
            cn.xiaofuge.deepseek.harness.infrastructure.digitalhuman.AggregatingRuntimeApprovalGateway gateway) {
        this.gateway = gateway;
    }

    @GetMapping("/pending")
    public Response<List<PendingApprovalDTO>> listPending() {
        List<PendingApprovalDTO> pending = gateway.listPending().stream()
                .map(view -> new PendingApprovalDTO(
                        view.approvalId(), view.sessionId(), view.toolName(),
                        view.displayCommand(), view.arguments(), view.createdAt()))
                .toList();
        return Response.success(pending);
    }

    /**
     * 提交裁决。
     *
     * @return 实际被裁决的条数；0 表示没有这条待办（可能已超时或已裁决）
     */
    @PostMapping("/{idOrSessionId}/resolve")
    public Response<Map<String, Object>> resolve(@PathVariable("idOrSessionId") String idOrSessionId,
                                                 @RequestBody(required = false) Map<String, String> body) {
        Verdict verdict = parseVerdict(body);
        if (verdict == null) {
            return Response.invalidArgument(
                    "verdict 必须是 ALLOW_ONCE / ALLOW_SESSION / DENY / CANCEL 之一");
        }

        boolean resolvedById = gateway.resolve(idOrSessionId, verdict);
        int resolved = resolvedById ? 1 : gateway.resolveSession(idOrSessionId, verdict);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("resolved", resolved);
        data.put("verdict", verdict.name());
        if (resolved == 0) {
            data.put("note", "没有匹配的待决审批（可能已超时或已裁决）");
        }
        return Response.success(data);
    }

    /** 兼容 verdict / decision 两个键，以及 allow-once 这种连字符写法。 */
    private static Verdict parseVerdict(Map<String, String> body) {
        if (body == null) {
            return null;
        }
        String raw = body.getOrDefault("verdict", body.get("decision"));
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Verdict.valueOf(raw.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
