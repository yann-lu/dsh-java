package cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository;

import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存事件存储：Stage 03 的占位实现，验证端口形状。
 *
 * <p>与 SessionLog 的分工：SessionLog 是"当前活着的这条会话"的 WAL；
 * 本类是"已落账"的账本（未来是数据库）。内存版两者内容几乎一样，
 * 但分开是为了让领域服务从现在起就只面向端口编程——第 07 站换 JDBC 时零改动。</p>
 */
public class InMemorySessionEventStore implements ISessionEventStore {

    private final Map<String, List<SessionEvent>> bySession = new ConcurrentHashMap<>();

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
}
