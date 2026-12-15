package cn.xiaofuge.deepseek.harness.infrastructure.adapter.eventstore;

import cn.xiaofuge.deepseek.harness.domain.session.event.adapter.repository.ISessionEventStore;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionEvent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SessionHeader;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceIntent;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.valobj.SurfaceOp;
import cn.xiaofuge.deepseek.harness.domain.session.event.service.SessionEventCodec;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.SessionEventMapper;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.SessionEventRow;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.SessionHeaderMapper;
import cn.xiaofuge.deepseek.harness.infrastructure.dao.SessionHeaderRow;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 事件存储的 JDBC 实现：把领域事件写进 {@code harness_session_event_log}，读时反向解码。
 *
 * <p>三个决定：</p>
 * <ul>
 *   <li><b>整条事件编码成一个 JSON 落 payload_json</b>：schema 里只有一列 payload，
 *       而事件变体有十种。拆成十张表/十组列是把查询需求提前固化，得不偿失；
 *       要按类型查时 event_type 列已经够用。</li>
 *   <li><b>批量写走循环单条 insert</b>：一轮对话最多几十条事件，换成 MyBatis batch
 *       executor 要引入 SqlSession 模板与事务边界；在「正确性优先」的阶段不值得。</li>
 *   <li><b>读出来立刻解码</b>：解码失败直接抛——库里存了不合法的数据是严重问题，
 *       静默跳过会让你以为会话「少了一段」却查不出原因。</li>
 * </ul>
 *
 * <p>事务边界：本站不开显式事务（单条 insert 自身原子）；第 08 站任务状态机需要
 * 「改状态 + 写事件」一起成功时再加。</p>
 *
 * @author luyan
 */
public class JdbcSessionEventStore implements ISessionEventStore {

    private static final int DEFAULT_LIMIT = 200;

    private final SessionEventMapper eventMapper;
    private final SessionHeaderMapper headerMapper;

    public JdbcSessionEventStore(SessionEventMapper eventMapper, SessionHeaderMapper headerMapper) {
        this.eventMapper = eventMapper;
        this.headerMapper = headerMapper;
    }

    @Override
    public void append(String sessionId, SessionEvent event) {
        eventMapper.insert(toRow(sessionId, event));
    }

    @Override
    public void appendBatch(String sessionId, List<SessionEvent> events) {
        for (SessionEvent event : events) {
            eventMapper.insert(toRow(sessionId, event));
        }
    }

    @Override
    public List<SessionEvent> readAll(String sessionId) {
        return eventMapper.selectBySession(sessionId).stream()
                .map(row -> SessionEventCodec.decode(row.payloadJson()))
                .toList();
    }

    @Override
    public List<SessionEvent> readAfter(String sessionId, long afterSeq) {
        return eventMapper.selectBySessionAfter(sessionId, afterSeq).stream()
                .map(row -> SessionEventCodec.decode(row.payloadJson()))
                .toList();
    }

    @Override
    public List<String> listHeaders() {
        return eventMapper.selectRecentSessionIds(DEFAULT_LIMIT);
    }

    @Override
    public void saveHeader(SessionHeader header) {
        SessionHeaderRow row = new SessionHeaderRow(
                header.sessionId(), header.createdAt(), header.cwd(), header.agentId());
        if (headerMapper.update(row) == 0) {
            headerMapper.insert(row);
        }
    }

    @Override
    public Optional<SessionHeader> findHeader(String sessionId) {
        return Optional.ofNullable(headerMapper.selectById(sessionId)).map(this::toHeader);
    }

    @Override
    public Optional<SessionHeader> findLatestHeaderByAgent(String agentId) {
        return Optional.ofNullable(headerMapper.selectLatestByAgent(agentId)).map(this::toHeader);
    }

    @Override
    public List<SessionHeader> listSessionHeaders(int limit) {
        int actual = limit > 0 ? limit : DEFAULT_LIMIT;
        return headerMapper.selectRecent(actual).stream().map(this::toHeader).toList();
    }

    private static SessionEventRow toRow(String sessionId, SessionEvent event) {
        SurfaceIntent intent = event.surfaceIntent();
        String surfaceOp = null;
        String sourceSeqs = null;
        if (intent != null) {
            surfaceOp = intent.surfaceOp() instanceof SurfaceOp.Replace
                    ? "replace"
                    : "append";
            if (intent.sourceEventSeqs() != null && !intent.sourceEventSeqs().isEmpty()) {
                sourceSeqs = intent.sourceEventSeqs().stream()
                        .map(String::valueOf)
                        .collect(Collectors.joining(","));
            }
        }
        return new SessionEventRow(
                null,
                sessionId,
                event.seq(),
                event.type().wireName(),
                event.time(),
                SessionEventCodec.encode(event),
                surfaceOp,
                sourceSeqs);
    }

    private SessionHeader toHeader(SessionHeaderRow row) {
        return new SessionHeader(row.sessionId(), row.agentId(), row.cwd(), row.createdAt());
    }
}
