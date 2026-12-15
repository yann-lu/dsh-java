package cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository;

import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionHeader;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存事件存储：单测与无数据库环境下使用。
 *
 * <p>与 SessionLog 的分工：SessionLog 是"当前活着的这条会话"的 WAL；
 * 本类是"已落账"的账本。内存版两者内容几乎一样，但分开是为了让领域服务
 * 只面向端口编程——第 07 站在基础设施里换成 JDBC，领域与用例零改动。</p>
 *
 * @author luyan
 */
public class InMemorySessionEventStore implements ISessionEventStore {

    private final Map<String, List<SessionEvent>> bySession = new ConcurrentHashMap<>();
    private final Map<String, SessionHeader> headers = new ConcurrentHashMap<>();

    @Override
    public void append(String sessionId, SessionEvent event) {
        bySession.computeIfAbsent(sessionId, k -> java.util.Collections.synchronizedList(new ArrayList<>()))
                .add(event);
    }

    @Override
    public void appendBatch(String sessionId, List<SessionEvent> events) {
        events.forEach(e -> append(sessionId, e));
    }

    @Override
    public List<SessionEvent> readAll(String sessionId) {
        List<SessionEvent> list = bySession.getOrDefault(sessionId, List.of());
        synchronized (list) {
            return List.copyOf(list);
        }
    }

    @Override
    public List<SessionEvent> readAfter(String sessionId, long afterSeq) {
        return readAll(sessionId).stream()
                .filter(e -> e.seq() > afterSeq)
                .toList();
    }

    @Override
    public List<String> listHeaders() {
        return List.copyOf(new LinkedHashMap<>(bySession).keySet());
    }

    @Override
    public void saveHeader(SessionHeader header) {
        headers.put(header.sessionId(), header);
    }

    @Override
    public Optional<SessionHeader> findHeader(String sessionId) {
        return Optional.ofNullable(headers.get(sessionId));
    }

    @Override
    public Optional<SessionHeader> findLatestHeaderByAgent(String agentId) {
        return headers.values().stream()
                .filter(h -> java.util.Objects.equals(agentId, h.agentId()))
                .max(java.util.Comparator.comparing(SessionHeader::createdAt));
    }

    @Override
    public List<SessionHeader> listSessionHeaders(int limit) {
        return headers.values().stream()
                .sorted(java.util.Comparator.comparing(SessionHeader::createdAt).reversed())
                .limit(Math.max(1, limit))
                .toList();
    }
}
