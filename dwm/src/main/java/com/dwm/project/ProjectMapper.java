package com.dwm.project;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ProjectMapper {

    @Insert("INSERT INTO dwm.project(team_id, code, name, description, owner_id) "
            + "VALUES(#{project.teamId}, #{project.code}, #{project.name}, #{project.description}, #{project.ownerId})")
    @Options(useGeneratedKeys = true, keyProperty = "project.id", keyColumn = "id")
    int insert(@Param("project") Project project);

    @Select("SELECT * FROM dwm.project WHERE id = #{id}")
    Project findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.project WHERE team_id = #{teamId} ORDER BY id")
    List<Project> findByTeam(@Param("teamId") Long teamId);

    @Select("SELECT COUNT(*) FROM dwm.project WHERE team_id = #{teamId} AND code = #{code}")
    int countByTeamAndCode(@Param("teamId") Long teamId, @Param("code") String code);

    @Update("UPDATE dwm.project SET name = #{project.name}, description = #{project.description} WHERE id = #{project.id}")
    int update(@Param("project") Project project);

    @Delete("DELETE FROM dwm.project WHERE id = #{id}")
    int delete(@Param("id") Long id);
}
