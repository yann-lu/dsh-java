package cn.xiaofuge.deepseek.harness.cases.task;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.cases.agent.AgentUseCase;
import cn.xiaofuge.deepseek.harness.domain.task.execution.adapter.port.ITaskExecutionPort;

import java.util.List;
import java.util.Map;

/**
 * 任务执行端口的用例层实现：复用第 04–07 站的 Agent 链路（ReAct / 三闸 / 事件落库）。
 *
 * <p>agentId 直接用任务会话的 sessionId——同一个标识，于是任务执行写下的对话事件
 * 与这个会话的事件日志天然对齐，第 07 站的恢复/查询都能直接用。</p>
 *
 * <p>简化说明：原版有独立的 {@code IModelExecutionPort} 直接调模型、不走 ReAct；
 * 这里复用 Agent 链路，多了工具能力反而更完整。</p>
 *
 * @author luyan
 */
public class AgentTaskExecutionPort implements ITaskExecutionPort {

    private final AgentUseCase agentUseCase;
    private final String defaultCwd;

    public AgentTaskExecutionPort(AgentUseCase agentUseCase, String defaultCwd) {
        this.agentUseCase = agentUseCase;
        this.defaultCwd = defaultCwd;
    }

    @Override
    public TaskExecutionOutcome execute(String sessionId, String prompt, List<String> enabledTools) {
        AgentMessageResponseDTO response = agentUseCase.sendMessage(new AgentMessageRequestDTO(
                sessionId, null, null, defaultCwd, prompt, null, null, null, null));
        if (response.error() != null && !response.error().isBlank()) {
            return TaskExecutionOutcome.fail(response.error());
        }
        return TaskExecutionOutcome.ok(lastAssistantContent(response.messages()));
    }

    /** 取最后一条 assistant 消息的文本作为任务产出。 */
    private static String lastAssistantContent(List<Map<String, Object>> messages) {
        if (messages == null) {
            return "";
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            Map<String, Object> message = messages.get(i);
            if ("assistant".equals(message.get("role"))) {
                Object content = message.get("content");
                return content == null ? "" : content.toString();
            }
        }
        return "";
    }
}
