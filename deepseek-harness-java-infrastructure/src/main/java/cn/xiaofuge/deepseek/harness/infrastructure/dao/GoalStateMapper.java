package cn.xiaofuge.deepseek.harness.infrastructure.dao;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 目标状态表的读写（每会话一条）。
 *
 * @author luyan
 */
@Mapper
public interface GoalStateMapper {

    @Insert("""
            INSERT INTO harness_goal_state
                (session_id, goal_id, revision, title, description, status, blocked_reason,
                 max_rounds, rounds_started, continuation_enabled, created_at, updated_at)
            VALUES
                (#{sessionId}, #{goalId}, #{revision}, #{title}, #{description}, #{status}, #{blockedReason},
                 #{maxRounds}, #{roundsStarted}, #{continuationEnabled}, #{createdAt}, #{updatedAt})
            ON DUPLICATE KEY UPDATE
                goal_id = VALUES(goal_id),
                revision = VALUES(revision),
                title = VALUES(title),
                description = VALUES(description),
                status = VALUES(status),
                blocked_reason = VALUES(blocked_reason),
                max_rounds = VALUES(max_rounds),
                rounds_started = VALUES(rounds_started),
                continuation_enabled = VALUES(continuation_enabled),
                updated_at = VALUES(updated_at)
            """)
    int save(GoalStateRow row);

    @Select("""
            SELECT session_id, goal_id, revision, title, description, status, blocked_reason,
                   max_rounds, rounds_started, continuation_enabled, created_at, updated_at
            FROM harness_goal_state
            WHERE session_id = #{sessionId}
            """)
    GoalStateRow selectBySessionId(@Param("sessionId") String sessionId);

    @Select("""
            SELECT session_id, goal_id, revision, title, description, status, blocked_reason,
                   max_rounds, rounds_started, continuation_enabled, created_at, updated_at
            FROM harness_goal_state
            ORDER BY updated_at DESC
            """)
    List<GoalStateRow> selectAll();
}
