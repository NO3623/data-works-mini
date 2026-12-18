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
public interface HqlScriptMapper {

    @Insert("INSERT INTO dwm.hql_script(repository_id, name, description, default_db, timeout_sec, current_version, enabled) "
            + "VALUES(#{script.repositoryId}, #{script.name}, #{script.description}, #{script.defaultDb}, "
            + "#{script.timeoutSec}, #{script.currentVersion}, #{script.enabled})")
    @Options(useGeneratedKeys = true, keyProperty = "script.id", keyColumn = "id")
    int insert(@Param("script") HqlScript script);

    @Select("SELECT * FROM dwm.hql_script WHERE id = #{id}")
    HqlScript findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.hql_script WHERE repository_id = #{repositoryId} ORDER BY id")
    List<HqlScript> findByRepository(@Param("repositoryId") Long repositoryId);

    @Select("SELECT COUNT(*) FROM dwm.hql_script WHERE repository_id = #{repositoryId} AND name = #{name}")
    int countByRepositoryAndName(@Param("repositoryId") Long repositoryId, @Param("name") String name);

    @Update("UPDATE dwm.hql_script SET name = #{script.name}, description = #{script.description}, "
            + "default_db = #{script.defaultDb}, timeout_sec = #{script.timeoutSec}, enabled = #{script.enabled} "
            + "WHERE id = #{script.id}")
    int update(@Param("script") HqlScript script);

    @Update("UPDATE dwm.hql_script SET current_version = #{versionNo} WHERE id = #{scriptId}")
    int updateCurrentVersion(@Param("scriptId") Long scriptId, @Param("versionNo") int versionNo);

    @Delete("DELETE FROM dwm.hql_script WHERE id = #{id}")
    int delete(@Param("id") Long id);
}
