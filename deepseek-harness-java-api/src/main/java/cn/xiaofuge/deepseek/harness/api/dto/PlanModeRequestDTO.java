package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 计划模式操作请求（enter/exit/state 用；agentId 或 sessionId 二选一）。
 *
 * @author luyan
 */
public record PlanModeRequestDTO(String agentId, String sessionId, String plan) {
}
