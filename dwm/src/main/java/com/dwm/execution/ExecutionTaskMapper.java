package com.dwm.execution;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Mapper
public interface ExecutionTaskMapper {

    @Insert("INSERT INTO dwm.execution_task(team_id, repository_id, connection_id, submitter_id, sql_text, "
            + "task_type, status, attempt, next_attempt_at, wait_reason, wait_since, lock_keys, "
            + "dag_run_id, dag_node_id, source_key, parser_mode) "
            + "VALUES(#{task.teamId}, #{task.repositoryId}, #{task.connectionId}, #{task.submitterId}, #{task.sqlText}, "
            + "#{task.taskType}, #{task.status}, #{task.attempt}, #{task.nextAttemptAt}, #{task.waitReason}, "
            + "#{task.waitSince}, #{task.lockKeys}, #{task.dagRunId}, #{task.dagNodeId}, #{task.sourceKey}, "
            + "#{task.parserMode})")
    @Options(useGeneratedKeys = true, keyProperty = "task.id", keyColumn = "id")
    int insert(@Param("task") ExecutionTask task);

    @Select("SELECT * FROM dwm.execution_task WHERE id = #{id}")
    ExecutionTask findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.execution_task WHERE team_id = #{teamId} ORDER BY id DESC")
    List<ExecutionTask> findByTeam(@Param("teamId") Long teamId);

    @Select("SELECT * FROM dwm.execution_task WHERE team_id = #{teamId} AND status = #{status} ORDER BY id DESC")
    List<ExecutionTask> findByTeamAndStatus(@Param("teamId") Long teamId, @Param("status") String status);

    @Select("SELECT * FROM dwm.execution_task WHERE id = #{id} FOR UPDATE")
    ExecutionTask findByIdForUpdate(@Param("id") Long id);

    @Select("SELECT * FROM dwm.execution_task WHERE status IN ('QUEUED','WAITING') "
            + "AND (next_attempt_at IS NULL OR next_attempt_at <= #{now}) ORDER BY queue_seq, id")
    List<ExecutionTask> findReady(@Param("now") Instant now);

    @Select("SELECT * FROM dwm.execution_task WHERE source_key = #{sourceKey} AND attempt = #{attempt}")
    ExecutionTask findBySourceKeyAndAttempt(@Param("sourceKey") String sourceKey, @Param("attempt") int attempt);

    @Select("SELECT * FROM dwm.execution_task WHERE dag_run_id = #{dagRunId} "
            + "AND dag_node_id = #{dagNodeId} AND attempt = #{attempt}")
    ExecutionTask findByDagNodeAttempt(@Param("dagRunId") Long dagRunId,
                                       @Param("dagNodeId") Long dagNodeId,
                                       @Param("attempt") int attempt);

    @Select("SELECT MAX(attempt) FROM dwm.execution_task WHERE dag_run_id = #{dagRunId} "
            + "AND dag_node_id = #{dagNodeId}")
    Integer maxAttemptByDagNode(@Param("dagRunId") Long dagRunId, @Param("dagNodeId") Long dagNodeId);

    @Select("SELECT COUNT(*) FROM dwm.execution_task WHERE status IN ('QUEUED','WAITING')")
    int countQueued();

    @Select("SELECT COUNT(*) FROM dwm.execution_task WHERE team_id = #{teamId} AND status IN ('QUEUED','WAITING')")
    int countQueuedByTeam(@Param("teamId") Long teamId);

    @Select("SELECT COUNT(*) FROM dwm.execution_task WHERE connection_id = #{connectionId} "
            + "AND status IN ('QUEUED','WAITING')")
    int countQueuedByConnection(@Param("connectionId") Long connectionId);

    @Select("SELECT COUNT(*) FROM dwm.execution_task WHERE status = 'RUNNING'")
    int countRunning();

    @Select("SELECT COUNT(*) FROM dwm.execution_task WHERE team_id = #{teamId} AND status = 'RUNNING'")
    int countRunningByTeam(@Param("teamId") Long teamId);

    @Select("SELECT COUNT(*) FROM dwm.execution_task WHERE repository_id = #{repositoryId} AND status = 'RUNNING'")
    int countRunningByRepository(@Param("repositoryId") Long repositoryId);

    @Select("SELECT COUNT(*) FROM dwm.execution_task WHERE dag_run_id = #{dagRunId} AND status = 'RUNNING'")
    int countRunningByDagRun(@Param("dagRunId") Long dagRunId);

    @Select("SELECT status AS status, COUNT(*) AS count FROM dwm.execution_task GROUP BY status ORDER BY status")
    List<Map<String, Object>> countByStatus();

    @Select("SELECT wait_reason AS reason, COUNT(*) AS count FROM dwm.execution_task "
            + "WHERE status IN ('QUEUED','WAITING') AND wait_reason IS NOT NULL GROUP BY wait_reason ORDER BY wait_reason")
    List<Map<String, Object>> countWaitReasons();

    @Select("SELECT team_id AS teamId, COUNT(*) AS count FROM dwm.execution_task "
            + "WHERE status IN ('QUEUED','WAITING') GROUP BY team_id ORDER BY team_id")
    List<Map<String, Object>> countQueuedByTeamGrouped();

    @Select("SELECT task_type AS type, COUNT(*) AS count FROM dwm.execution_task "
            + "WHERE status = 'RUNNING' GROUP BY task_type ORDER BY task_type")
    List<Map<String, Object>> countRunningByType();

    @Select("SELECT task_type AS type, COUNT(*) AS count FROM dwm.execution_task "
            + "WHERE team_id = #{teamId} AND status = 'RUNNING' GROUP BY task_type ORDER BY task_type")
    List<Map<String, Object>> countRunningByTypeForTeam(@Param("teamId") Long teamId);

    @Select("SELECT team_id AS teamId, COUNT(*) AS count FROM dwm.execution_task "
            + "WHERE status = 'RUNNING' GROUP BY team_id ORDER BY team_id")
    List<Map<String, Object>> countRunningByTeamGrouped();

    @Select("SELECT status AS status, COUNT(*) AS count FROM dwm.execution_task "
            + "WHERE team_id = #{teamId} GROUP BY status ORDER BY status")
    List<Map<String, Object>> countByStatusForTeam(@Param("teamId") Long teamId);

    @Select("SELECT wait_reason AS reason, COUNT(*) AS count FROM dwm.execution_task "
            + "WHERE team_id = #{teamId} AND status IN ('QUEUED','WAITING') AND wait_reason IS NOT NULL "
            + "GROUP BY wait_reason ORDER BY wait_reason")
    List<Map<String, Object>> countWaitReasonsForTeam(@Param("teamId") Long teamId);

    @Update("UPDATE dwm.execution_task SET status = #{status}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND status = #{expectedStatus}")
    int updateStatus(@Param("id") Long id,
                     @Param("status") String status,
                     @Param("expectedStatus") String expectedStatus);

    @Update("UPDATE dwm.execution_task SET wait_reason = #{reason}, wait_since = #{since}, "
            + "updated_at = CURRENT_TIMESTAMP WHERE id = #{id} AND status IN ('QUEUED','WAITING')")
    int updateWaitIfQueued(@Param("id") Long id, @Param("reason") String reason, @Param("since") Instant since);

    @Update("UPDATE dwm.execution_task SET lock_keys = #{lockKeys}, updated_at = CURRENT_TIMESTAMP WHERE id = #{id}")
    int updateLockKeys(@Param("id") Long id, @Param("lockKeys") String lockKeys);

    @Update("UPDATE dwm.execution_task SET started_at = #{startedAt}, status = 'RUNNING', "
            + "wait_reason = NULL, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND status IN ('QUEUED','WAITING')")
    int markRunning(@Param("id") Long id, @Param("startedAt") Instant startedAt);

    @Update("UPDATE dwm.execution_task SET attempt = attempt + 1, status = 'QUEUED', "
            + "next_attempt_at = #{nextAttemptAt}, wait_reason = NULL, wait_since = NULL, "
            + "error_code = NULL, error_message = NULL, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND status = 'RUNNING'")
    int markRetry(@Param("id") Long id, @Param("nextAttemptAt") Instant nextAttemptAt);

    @Update("UPDATE dwm.execution_task SET finished_at = #{finishedAt}, status = #{status}, "
            + "error_code = #{errorCode}, error_message = #{errorMessage}, "
            + "wait_reason = NULL, wait_since = NULL, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND status IN ('RUNNING','QUEUED','WAITING')")
    int finish(@Param("id") Long id,
               @Param("status") String status,
               @Param("errorCode") String errorCode,
               @Param("errorMessage") String errorMessage,
               @Param("finishedAt") Instant finishedAt);

    @Update("UPDATE dwm.execution_task SET status = 'CANCELLED', finished_at = #{finishedAt}, "
            + "error_code = 'CANCELLED', error_message = #{message}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND status IN ('QUEUED','WAITING','RUNNING')")
    int cancel(@Param("id") Long id, @Param("finishedAt") Instant finishedAt, @Param("message") String message);

    @Update("UPDATE dwm.execution_task SET status = 'CANCELLED', finished_at = #{finishedAt}, "
            + "error_code = 'CANCELLED', error_message = #{message}, wait_reason = NULL, wait_since = NULL, "
            + "updated_at = CURRENT_TIMESTAMP WHERE id = #{id} AND status IN ('QUEUED','WAITING')")
    int cancelQueued(@Param("id") Long id, @Param("finishedAt") Instant finishedAt, @Param("message") String message);

    @Update("UPDATE dwm.execution_task SET status = 'INTERRUPTED', finished_at = #{finishedAt}, "
            + "error_code = 'INTERRUPTED', error_message = '服务重启导致执行中断', updated_at = CURRENT_TIMESTAMP "
            + "WHERE status = 'RUNNING'")
    int interruptRunning(@Param("finishedAt") Instant finishedAt);

    @Select("SELECT * FROM dwm.execution_task WHERE status = 'RUNNING'")
    List<ExecutionTask> findRunning();

    @Select("SELECT * FROM dwm.execution_task WHERE status = 'INTERRUPTED'")
    List<ExecutionTask> findInterrupted();
}
