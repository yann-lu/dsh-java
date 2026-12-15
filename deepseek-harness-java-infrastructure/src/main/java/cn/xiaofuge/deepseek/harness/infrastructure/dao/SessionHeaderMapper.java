package cn.xiaofuge.deepseek.harness.infrastructure.dao;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 会话头表的读写。
 *
 * <p>为什么 upsert 用「先查后写」而不是 {@code ON DUPLICATE KEY UPDATE}：
 * 那是 MySQL 方言，本仓库的 schema 同时兼容 standalone H2（MODE=MySQL），
 * 而会话是单写者（一个 agentId 同一时刻只有一个 RUNNING 实例），不存在并发 upsert。</p>
 *
 * @author luyan
 */
@Mapper
public interface SessionHeaderMapper {

    @Select("""
            SELECT session_id, created_at, cwd, agent_preset AS agent_id
            FROM harness_session_header
            WHERE session_id = #{sessionId}
            """)
    SessionHeaderRow selectById(@Param("sessionId") String sessionId);

    @Select("""
            SELECT session_id, created_at, cwd, agent_preset AS agent_id
            FROM harness_session_header
            WHERE agent_preset = #{agentId}
            ORDER BY created_at DESC
            LIMIT 1
            """)
    SessionHeaderRow selectLatestByAgent(@Param("agentId") String agentId);

    @Select("""
            SELECT session_id, created_at, cwd, agent_preset AS agent_id
            FROM harness_session_header
            ORDER BY created_at DESC
            LIMIT #{limit}
            """)
    List<SessionHeaderRow> selectRecent(@Param("limit") int limit);

    @Insert("""
            INSERT INTO harness_session_header
                (session_id, version, created_at, cwd, seed_length, delegation_depth, agent_preset)
            VALUES
                (#{sessionId}, 1, #{createdAt}, #{cwd}, 0, 0, #{agentId})
            """)
    int insert(SessionHeaderRow row);

    @Update("""
            UPDATE harness_session_header
            SET version = version + 1, cwd = #{cwd}, agent_preset = #{agentId}
            WHERE session_id = #{sessionId}
            """)
    int update(SessionHeaderRow row);
}
