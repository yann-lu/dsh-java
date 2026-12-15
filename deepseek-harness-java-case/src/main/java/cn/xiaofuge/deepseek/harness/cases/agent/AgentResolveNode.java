package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.cases.orchestration.AbstractStrategyRouter;
import cn.xiaofuge.deepseek.harness.cases.orchestration.AgentMessageContext;
import cn.xiaofuge.deepseek.harness.cases.orchestration.StrategyHandler;
import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentRun;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentRunRegistry;
import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.ISessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 节点一：把这个 agentId 对应的 Agent 实例拿出来（没有就建，或从库里恢复），并同步 cwd。
 *
 * <p>三件事：</p>
 * <ol>
 *   <li><b>取 / 建 / 恢复</b>：内存里没有这个实例时，先按 agentId 去会话头里找最近一次会话，
 *       找到就把事件回放成 SessionLog——这是「重启后接着聊」的入口；找不到才建新的。</li>
 *   <li><b>同步 cwd</b>：请求里的 cwd 和实例当前的不一致时，<b>重建工具</b>而不是改字段
 *       （工具在构造时捕获了 cwd）；同时更新会话头，否则下次恢复会回到旧目录。</li>
 *   <li><b>提前拒绝并发</b>：实例正在跑就报错。真正的原子判定在 Dispatch 节点。</li>
 * </ol>
 *
 * @author luyan
 */
public class AgentResolveNode extends AbstractStrategyRouter<AgentMessageRequestDTO, AgentMessageContext,
        AgentMessageResponseDTO> {

    private static final Logger log = LoggerFactory.getLogger(AgentResolveNode.class);

    private final AgentRunRegistry registry;
    private final ISessionEventStore eventStore;

    public AgentResolveNode(AgentRunRegistry registry, ISessionEventStore eventStore,
                            StrategyHandler<AgentMessageRequestDTO, AgentMessageContext,
                                    AgentMessageResponseDTO> next) {
        super(next);
        this.registry = registry;
        this.eventStore = eventStore;
    }

    @Override
    protected AgentMessageResponseDTO doApply(AgentMessageRequestDTO request, AgentMessageContext context) {
        Path requestedCwd = toPath(request.cwd());
        AgentRun agent = registry.find(request.agentId())
                .orElseGet(() -> resolveOrRestore(request.agentId(), requestedCwd));

        // cwd 变了 → 必须换一套工具。只更新 AgentRun.cwd 字段是无效的，
        // 因为 FsReadTool/FsWriteTool 在构造时就把 Path 捕获进字段了。
        if (requestedCwd != null && !requestedCwd.equals(agent.cwd())) {
            log.info("[Resolve] agentId={} 切换工作目录 {} → {}", request.agentId(), agent.cwd(), requestedCwd);
            final AgentRun previous = agent;
            agent = registry.updateCwd(request.agentId(), requestedCwd)
                    .orElseThrow(() -> new IllegalStateException("Agent 实例在切换 cwd 时消失：" + request.agentId()));
            saveHeader(agent, headerCreatedAt(agent.sessionId()));
            log.debug("[Resolve] 会话头 cwd 已更新 {} → {}", previous.cwd(), agent.cwd());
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

    /**
     * 内存里没有实例：先尝试按 agentId 恢复，失败才新建。
     *
     * <p>恢复用「最近一次」的会话头：同一个 agentId 可能有过多个会话（比如清空重来），
     * 用户期待的永远是最近那段。</p>
     */
    private AgentRun resolveOrRestore(String agentId, Path requestedCwd) {
        if (eventStore != null) {
            Optional<SessionHeader> header = eventStore.findLatestHeaderByAgent(agentId);
            if (header.isPresent()) {
                List<SessionEvent> events = eventStore.readAll(header.get().sessionId());
                if (!events.isEmpty()) {
                    Path cwd = requestedCwd != null ? requestedCwd : toPathOrNull(header.get().cwd());
                    AgentRun restored = registry.restore(agentId, header.get().sessionId(), events, cwd);
                    saveHeader(restored, header.get().createdAt());
                    log.info("[Resolve] 恢复会话 agentId={} sessionId={} 事件 {} 条，lastSeq={}",
                            agentId, restored.sessionId(), events.size(), restored.sessionLog().lastSeq());
                    return restored;
                }
            }
        }
        AgentRun created = registry.resolve(agentId, requestedCwd);
        saveHeader(created, Instant.now());
        return created;
    }

    private void saveHeader(AgentRun agent, Instant createdAt) {
        if (eventStore == null) {
            return;
        }
        eventStore.saveHeader(new SessionHeader(
                agent.sessionId(), agent.agentId(), agent.cwd().toString(), createdAt));
    }

    private Instant headerCreatedAt(String sessionId) {
        if (eventStore == null) {
            return Instant.now();
        }
        return eventStore.findHeader(sessionId).map(SessionHeader::createdAt).orElse(Instant.now());
    }

    private static Path toPath(String cwd) {
        if (cwd == null || cwd.isBlank()) {
            return null;
        }
        return Path.of(cwd).toAbsolutePath().normalize();
    }

    private static Path toPathOrNull(String cwd) {
        if (cwd == null || cwd.isBlank()) {
            return null;
        }
        return Path.of(cwd);
    }
}
