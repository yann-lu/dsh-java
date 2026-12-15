package cn.xiaofuge.deepseek.harness.infrastructure.dao;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 事件表的读写（注解 SQL，不上 XML）。
 *
 * <p>只做「追加 + 按会话读」两种操作——事件是不可变事实，没有 update/delete。
 * {@code UNIQUE(session_id, seq)} 是幂等与全序的保证，重复插入会直接报错，
 * 而不是悄悄写脏数据。</p>
 *
 * @author luyan
 */
@Mapper
public interface SessionEventMapper {

    @Insert("""
            INSERT INTO harness_session_event_log
                (session_id, seq, event_type, event_time, payload_json, surface_op, source_event_seqs)
            VALUES
                (#{sessionId}, #{seq}, #{eventType}, #{eventTime}, #{payloadJson}, #{surfaceOp}, #{sourceEventSeqs})
            """)
    int insert(SessionEventRow row);

    @Select("""
            SELECT id, session_id, seq, event_type, event_time, payload_json, surface_op, source_event_seqs
            FROM harness_session_event_log
            WHERE session_id = #{sessionId}
            ORDER BY seq ASC
            """)
    List<SessionEventRow> selectBySession(@Param("sessionId") String sessionId);

    @Select("""
            SELECT id, session_id, seq, event_type, event_time, payload_json, surface_op, source_event_seqs
            FROM harness_session_event_log
            WHERE session_id = #{sessionId} AND seq > #{afterSeq}
            ORDER BY seq ASC
            """)
    List<SessionEventRow> selectBySessionAfter(@Param("sessionId") String sessionId,
                                               @Param("afterSeq") long afterSeq);

    @Select("""
            SELECT session_id FROM harness_session_header
            ORDER BY created_at DESC
            LIMIT #{limit}
            """)
    List<String> selectRecentSessionIds(@Param("limit") int limit);
}
