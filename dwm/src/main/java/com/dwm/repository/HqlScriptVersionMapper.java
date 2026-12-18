package com.dwm.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface HqlScriptVersionMapper {

    @Insert("INSERT INTO dwm.hql_script_version(script_id, version_no, content, created_by) "
            + "VALUES(#{version.scriptId}, #{version.versionNo}, #{version.content}, #{version.createdBy})")
    @Options(useGeneratedKeys = true, keyProperty = "version.id", keyColumn = "id")
    int insert(@Param("version") HqlScriptVersion version);

    @Select("SELECT * FROM dwm.hql_script_version WHERE script_id = #{scriptId} AND version_no = #{versionNo}")
    HqlScriptVersion find(@Param("scriptId") Long scriptId, @Param("versionNo") int versionNo);

    @Select("SELECT * FROM dwm.hql_script_version WHERE script_id = #{scriptId} ORDER BY version_no")
    List<HqlScriptVersion> findByScript(@Param("scriptId") Long scriptId);
}
