package cn.xiaofuge.deepseek.harness.infrastructure.dao;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 任务状态机的 SQL：写入 + 条件迁移（CAS）+ 按状态查询。
 *
 * <p>条件迁移是这个表最核心的一句 SQL：
 * {@code UPDATE ... SET status = to WHERE session_id = ? AND status = from}。
 * 返回受影响行数，0 就是没抢到——并发下只有一个人能推进状态。</p>
 *
 * @author luyan
 */
@Mapper
public interface TaskRepositoryMapper {

    @Insert("""
            INSERT INTO harness_session
                (session_id, workspace_id, profile_code, execution_mode, resolved_model, channel_code, status, created_at)
            VALUES
                (#{sessionId}, #{workspaceId}, #{profileCode}, #{executionMode}, #{resolvedModel}, NULL, #{status}, #{createdAt})
            """)
    int insertSession(TaskSessionRow row);

    @Insert("""
            INSERT INTO harness_task
                (task_id, session_id, prompt, enabled_tools_json, status, submitted_at)
            VALUES
                (#{taskId}, #{sessionId}, #{prompt}, #{enabledToolsJson}, #{status}, #{submittedAt})
            """)
    int insertTask(TaskRow row);

    @Select("""
            SELECT t.task_id, t.session_id, t.prompt, t.enabled_tools_json,
                   s.status AS status, t.submitted_at, s.profile_code, s.workspace_id
            FROM harness_task t
            JOIN harness_session s ON s.session_id = t.session_id
            WHERE t.session_id = #{sessionId}
            """)
    TaskViewRow selectBySessionId(@Param("sessionId") String sessionId);

    @Select("""
            SELECT t.task_id, t.session_id, t.prompt, t.enabled_tools_json,
                   s.status AS status, t.submitted_at, s.profile_code, s.workspace_id
            FROM harness_task t
            JOIN harness_session s ON s.session_id = t.session_id
            WHERE s.status = #{status}
            ORDER BY t.submitted_at DESC
            LIMIT #{limit}
            """)
    List<TaskViewRow> selectByStatus(@Param("status") String status, @Param("limit") int limit);

    @Update("""
            UPDATE harness_session
            SET status = #{to}
            WHERE session_id = #{sessionId} AND status = #{from}
            """)
    int updateSessionStatus(@Param("sessionId") String sessionId,
                            @Param("from") String from,
                            @Param("to") String to);

    /** 镜像列：与会话表在同一个事务里一起更新，查询时并不会读它。 */
    @Update("""
            UPDATE harness_task
            SET status = #{to}
            WHERE session_id = #{sessionId}
            """)
    int updateTaskStatus(@Param("sessionId") String sessionId, @Param("to") String to);
}
