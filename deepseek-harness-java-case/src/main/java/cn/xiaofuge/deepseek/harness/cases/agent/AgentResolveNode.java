package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.cases.orchestration.AbstractStrategyRouter;
import cn.xiaofuge.deepseek.harness.cases.orchestration.AgentMessageContext;
import cn.xiaofuge.deepseek.harness.cases.orchestration.StrategyHandler;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentRun;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentRunRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/**
 * 节点一：把这个 agentId 对应的 Agent 实例拿出来（没有就建），并让它的 cwd 与请求一致。
 *
 * <p>它不产出响应，永远返回 null 交给下一个节点。它的全部价值在「副作用」：
 * 让后续节点能拿到一个可用的 {@link AgentRun}。</p>
 *
 * <p>三件必须做的事：</p>
 * <ol>
 *   <li><b>取/建实例</b>：同一个 agentId 复用同一个 SessionLog，这是多轮对话的前提。</li>
 *   <li><b>同步 cwd</b>：请求里的 cwd 和实例当前的不一致时，<b>重建工具</b>而不是改字段
 *       （工具在构造时捕获了 cwd，改字段无效——这是第 05 站最容易踩的坑）。</li>
 *   <li><b>提前拒绝并发</b>：实例正在跑就报错。真正的原子判定在 Dispatch 节点，
 *       这里只是让错误更早、更容易看懂。</li>
 * </ol>
 *
 * @author luyan
 */
public class AgentResolveNode extends AbstractStrategyRouter<AgentMessageRequestDTO, AgentMessageContext,
        AgentMessageResponseDTO> {

    private static final Logger log = LoggerFactory.getLogger(AgentResolveNode.class);

    private final AgentRunRegistry registry;

    public AgentResolveNode(AgentRunRegistry registry,
                            StrategyHandler<AgentMessageRequestDTO, AgentMessageContext,
                                    AgentMessageResponseDTO> next) {
        super(next);
        this.registry = registry;
    }

    @Override
    protected AgentMessageResponseDTO doApply(AgentMessageRequestDTO request, AgentMessageContext context) {
        Path requestedCwd = toPath(request.cwd());
        AgentRun agent = registry.resolve(request.agentId(), requestedCwd);

        // cwd 变了 → 必须换一套工具。只更新 AgentRun.cwd 字段是无效的，
        // 因为 FsReadTool/FsWriteTool 在构造时就把 Path 捕获进字段了。
        if (requestedCwd != null && !requestedCwd.equals(agent.cwd())) {
            log.info("[Resolve] agentId={} 切换工作目录 {} → {}", request.agentId(), agent.cwd(), requestedCwd);
            agent = registry.updateCwd(request.agentId(), requestedCwd)
                    .orElseThrow(() -> new IllegalStateException("Agent 实例在切换 cwd 时消失：" + request.agentId()));
        }

        if (request.approvalMode() != null && !request.approvalMode().isBlank()) {
            agent.configureApprovalMode(request.approvalMode());
        }

        if (agent.phase() == AgentRun.Phase.RUNNING) {
            // 流式 sink 是单实例字段，两条流同时跑会互相覆盖。宁可明确报错，也不要静默串流。
            throw new IllegalStateException(
                    "Agent " + request.agentId() + " 正在执行上一轮，请等它结束再发消息");
        }

        context.agent(agent);
        log.info("[Resolve] agentId={} sessionId={} cwd={} phase={}",
                agent.agentId(), agent.sessionId(), agent.cwd(), agent.phase());
        return null;
    }

    private static Path toPath(String cwd) {
        if (cwd == null || cwd.isBlank()) {
            return null;
        }
        return Path.of(cwd).toAbsolutePath().normalize();
    }
}
