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
public interface RequirementMapper {

    @Insert("INSERT INTO dwm.requirement(project_id, code, title, description, status, owner_id) "
            + "VALUES(#{requirement.projectId}, #{requirement.code}, #{requirement.title}, "
            + "#{requirement.description}, #{requirement.status}, #{requirement.ownerId})")
    @Options(useGeneratedKeys = true, keyProperty = "requirement.id", keyColumn = "id")
    int insert(@Param("requirement") Requirement requirement);

    @Select("SELECT * FROM dwm.requirement WHERE id = #{id}")
    Requirement findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.requirement WHERE project_id = #{projectId} ORDER BY id")
    List<Requirement> findByProject(@Param("projectId") Long projectId);

    @Select("SELECT COUNT(*) FROM dwm.requirement WHERE project_id = #{projectId} AND code = #{code}")
    int countByProjectAndCode(@Param("projectId") Long projectId, @Param("code") String code);

    @Update("UPDATE dwm.requirement SET title = #{requirement.title}, description = #{requirement.description}, "
            + "status = #{requirement.status} WHERE id = #{requirement.id}")
    int update(@Param("requirement") Requirement requirement);

    @Delete("DELETE FROM dwm.requirement WHERE id = #{id}")
    int delete(@Param("id") Long id);
}
