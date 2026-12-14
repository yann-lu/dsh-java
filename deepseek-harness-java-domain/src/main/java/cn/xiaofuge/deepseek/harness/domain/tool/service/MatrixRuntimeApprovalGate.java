package cn.xiaofuge.deepseek.harness.domain.tool.service;

import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.ApprovalMode;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * 基于权限矩阵的运行期门禁。
 *
 * <p>判定顺序只有四步，每一步都提前返回，读起来和写起来都只有一屏：</p>
 * <ol>
 *   <li>本会话已放行过这个工具 → ALLOW（allow-session 的记忆）</li>
 *   <li>模式是 FULL_OPEN / AUTO_APPROVE → ALLOW</li>
 *   <li>矩阵里没有这个工具 → ALLOW</li>
 *   <li>否则问人：走 {@code askHandler}，按四分支处理</li>
 * </ol>
 *
 * <p>{@code askHandler} 为 null 时<b>拒绝</b>而不是放行——装配层忘了接 Broker
 * 是配置错误，配置错误的方向必须是「更保守」，否则就变成静默提权。</p>
 *
 * <p>会话级放行集合是<b>实例字段</b>，跟着 AgentRun 走：一个会话点了「本会话放行」，
 * 另一个会话不受影响。做成全局静态会串味，且重启后语义也不对。</p>
 *
 * @author luyan
 */
public final class MatrixRuntimeApprovalGate implements RuntimeApprovalGate {

    private final PermissionMatrix matrix;
    private final String sessionId;
    private final Function<ApprovalRequest, Verdict> askHandler;

    /** 本会话内已放行的工具名（allow-session 的结果）。 */
    private final Set<String> sessionAllowed = ConcurrentHashMap.newKeySet();

    private volatile ApprovalMode approvalMode = ApprovalMode.REQUEST_APPROVAL;

    public MatrixRuntimeApprovalGate(PermissionMatrix matrix,
                                     String sessionId,
                                     Function<ApprovalRequest, Verdict> askHandler) {
        this.matrix = matrix == null ? PermissionMatrix.empty() : matrix;
        this.sessionId = sessionId;
        this.askHandler = askHandler;
    }

    /** 请求里带了 approvalMode 时由 Resolve 节点同步过来。 */
    public void setApprovalMode(ApprovalMode mode) {
        this.approvalMode = mode == null ? ApprovalMode.REQUEST_APPROVAL : mode;
    }

    public ApprovalMode approvalMode() {
        return approvalMode;
    }

    @Override
    public boolean requiresApproval(String toolName) {
        if (toolName == null || sessionAllowed.contains(toolName)) {
            return false;
        }
        if (approvalMode != ApprovalMode.REQUEST_APPROVAL) {
            return false;
        }
        return matrix.requires(toolName);
    }

    @Override
    public Decision check(String toolName, Map<String, Object> arguments) {
        if (toolName == null) {
            return Decision.DENY;
        }
        if (sessionAllowed.contains(toolName)) {
            return Decision.ALLOW;
        }
        if (approvalMode == ApprovalMode.FULL_OPEN || approvalMode == ApprovalMode.AUTO_APPROVE) {
            return Decision.ALLOW;
        }
        if (!matrix.requires(toolName)) {
            return Decision.ALLOW;
        }
        if (askHandler == null) {
            // 没接 Broker = 装配错误；宁可拒绝也不要静默放行
            return Decision.DENY;
        }
        Verdict verdict = askHandler.apply(new ApprovalRequest(
                sessionId, toolName, summarize(toolName, arguments), arguments));
        if (verdict == null) {
            return Decision.DENY;
        }
        return switch (verdict) {
            case ALLOW_ONCE -> Decision.ALLOW;
            case ALLOW_SESSION -> {
                sessionAllowed.add(toolName);
                yield Decision.ALLOW;
            }
            case DENY, CANCEL -> Decision.DENY;
        };
    }

    /** 给前端看的摘要：人审批时看的是「要跑哪条命令 / 写哪个文件」，不是一个工具名。 */
    static String summarize(String toolName, Map<String, Object> arguments) {
        if (arguments != null) {
            for (String key : new String[]{"command", "path", "directory"}) {
                Object value = arguments.get(key);
                if (value != null && !value.toString().isBlank()) {
                    return value.toString();
                }
            }
        }
        return toolName;
    }
}
