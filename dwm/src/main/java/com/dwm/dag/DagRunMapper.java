package com.dwm.dag;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface DagRunMapper {

    @Insert("INSERT INTO dwm.dag_run(dag_id, dag_version, team_id, repository_id, graph_snapshot, status, params, "
            + "triggered_by, rerun_of, rerun_mode, created_by, updated_by) "
            + "VALUES(#{run.dagId}, #{run.dagVersion}, #{run.teamId}, #{run.repositoryId}, #{run.graphSnapshot}, "
            + "#{run.status}, #{run.params}, #{run.triggeredBy}, #{run.rerunOf}, #{run.rerunMode}, "
            + "#{run.createdBy}, #{run.updatedBy})")
    @Options(useGeneratedKeys = true, keyProperty = "run.id", keyColumn = "id")
    int insert(@Param("run") DagRun run);

    @Select("SELECT * FROM dwm.dag_run WHERE id = #{id}")
    DagRun findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.dag_run WHERE id = #{id} FOR UPDATE")
    DagRun findByIdForUpdate(@Param("id") Long id);

    @Select("SELECT * FROM dwm.dag_run WHERE team_id = #{teamId} ORDER BY id DESC")
    List<DagRun> findByTeam(@Param("teamId") Long teamId);

    @Select("SELECT * FROM dwm.dag_run WHERE dag_id = #{dagId} AND status IN ('QUEUED','RUNNING','PAUSED') "
            + "ORDER BY id DESC")
    List<DagRun> findActiveByDag(@Param("dagId") Long dagId);

    @Select("SELECT * FROM dwm.dag_run WHERE status IN ('QUEUED','RUNNING') ORDER BY id")
    List<DagRun> findSchedulable();

    @Select("SELECT COUNT(*) FROM dwm.dag_run WHERE dag_id = #{dagId}")
    int countByDag(@Param("dagId") Long dagId);

    @Update("UPDATE dwm.dag_run SET status = #{status}, started_at = #{startedAt}, finished_at = #{finishedAt}, "
            + "updated_at = CURRENT_TIMESTAMP WHERE id = #{id}")
    int updateStatus(@Param("id") Long id,
                     @Param("status") String status,
                     @Param("startedAt") Instant startedAt,
                     @Param("finishedAt") Instant finishedAt);
}
