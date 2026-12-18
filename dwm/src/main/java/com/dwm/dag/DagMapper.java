package com.dwm.dag;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface DagMapper {

    @Insert("INSERT INTO dwm.dag(repository_id, team_id, name, version, enabled, failure_policy, timeout_sec, "
            + "max_parallel, created_by, updated_by) VALUES(#{dag.repositoryId}, #{dag.teamId}, #{dag.name}, "
            + "#{dag.version}, #{dag.enabled}, #{dag.failurePolicy}, #{dag.timeoutSec}, #{dag.maxParallel}, "
            + "#{dag.createdBy}, #{dag.updatedBy})")
    @Options(useGeneratedKeys = true, keyProperty = "dag.id", keyColumn = "id")
    int insert(@Param("dag") Dag dag);

    @Select("SELECT * FROM dwm.dag WHERE id = #{id}")
    Dag findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.dag WHERE id = #{id} AND deleted_at IS NULL")
    Dag findActiveById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.dag WHERE repository_id = #{repositoryId} AND deleted_at IS NULL ORDER BY id")
    List<Dag> findByRepository(@Param("repositoryId") Long repositoryId);

    @Select("SELECT * FROM dwm.dag WHERE team_id = #{teamId} AND name = #{name} AND deleted_at IS NULL")
    Dag findActiveByTeamAndName(@Param("teamId") Long teamId, @Param("name") String name);

    @Update("UPDATE dwm.dag SET name = #{dag.name}, enabled = #{dag.enabled}, failure_policy = #{dag.failurePolicy}, "
            + "timeout_sec = #{dag.timeoutSec}, max_parallel = #{dag.maxParallel}, version = #{dag.version}, "
            + "updated_by = #{dag.updatedBy}, updated_at = CURRENT_TIMESTAMP WHERE id = #{dag.id}")
    int update(@Param("dag") Dag dag);

    @Update("UPDATE dwm.dag SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP WHERE id = #{id}")
    int softDelete(@Param("id") Long id);

    @Delete("DELETE FROM dwm.dag WHERE id = #{id}")
    int hardDelete(@Param("id") Long id);
}
