package com.dwm.repository;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface RepositoryMapper {

    @Insert("INSERT INTO dwm.repository(project_id, name, description, default_connection_id, layout) "
            + "VALUES(#{repository.projectId}, #{repository.name}, #{repository.description}, "
            + "#{repository.defaultConnectionId}, #{repository.layout})")
    @Options(useGeneratedKeys = true, keyProperty = "repository.id", keyColumn = "id")
    int insert(@Param("repository") Repository repository);

    @Select("SELECT * FROM dwm.repository WHERE id = #{id}")
    Repository findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.repository WHERE id = #{id} AND deleted_at IS NULL")
    Repository findActiveById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.repository WHERE project_id = #{projectId} AND deleted_at IS NULL ORDER BY id")
    List<Repository> findByProject(@Param("projectId") Long projectId);

    @Select("SELECT COUNT(*) FROM dwm.repository WHERE project_id = #{projectId} AND name = #{name}")
    int countByProjectAndName(@Param("projectId") Long projectId, @Param("name") String name);

    @Update("UPDATE dwm.repository SET name = #{repository.name}, description = #{repository.description}, "
            + "default_connection_id = #{repository.defaultConnectionId}, layout = #{repository.layout} "
            + "WHERE id = #{repository.id}")
    int update(@Param("repository") Repository repository);

    @Update("UPDATE dwm.repository SET deleted_at = CURRENT_TIMESTAMP WHERE id = #{id}")
    int softDelete(@Param("id") Long id);

    @Update("UPDATE dwm.repository SET deleted_at = NULL WHERE id = #{id}")
    int restore(@Param("id") Long id);

    @Delete("DELETE FROM dwm.repository WHERE id = #{id}")
    int hardDelete(@Param("id") Long id);

    @Select("SELECT COUNT(*) FROM dwm.hql_script WHERE repository_id = #{repositoryId}")
    int countScripts(@Param("repositoryId") Long repositoryId);

    @Select("SELECT COUNT(*) FROM dwm.repo_sample WHERE repository_id = #{repositoryId}")
    int countSamples(@Param("repositoryId") Long repositoryId);

    @Select("SELECT COUNT(*) FROM dwm.dag WHERE repository_id = #{repositoryId}")
    int countDags(@Param("repositoryId") Long repositoryId);
}
