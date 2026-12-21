package com.dwm.team;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface TeamMapper {

    @Insert("INSERT INTO dwm.team(code, name, description, created_by) VALUES(#{team.code}, #{team.name}, #{team.description}, #{team.createdBy})")
    @Options(useGeneratedKeys = true, keyProperty = "team.id", keyColumn = "id")
    int insert(@Param("team") Team team);

    @Select("SELECT * FROM dwm.team WHERE id = #{id}")
    Team findById(@Param("id") Long id);

    /** 行锁：串行化同一团队内的成员/角色变更，保证“至少保留一名管理员”检查不被并发绕过。 */
    @Select("SELECT * FROM dwm.team WHERE id = #{id} FOR UPDATE")
    Team lockById(@Param("id") Long id);

    @Select("SELECT COUNT(*) FROM dwm.team WHERE code = #{code}")
    int countByCode(@Param("code") String code);

    @Select("SELECT * FROM dwm.team ORDER BY id")
    List<Team> findAll();

    @Select("SELECT id FROM dwm.team WHERE paused = TRUE ORDER BY id")
    List<Long> findPausedTeamIds();

    @Update("UPDATE dwm.team SET paused = #{paused}, updated_at = CURRENT_TIMESTAMP WHERE id = #{teamId}")
    int updatePaused(@Param("teamId") Long teamId, @Param("paused") boolean paused);

    @Select("SELECT t.* FROM dwm.team t JOIN dwm.team_member m ON m.team_id = t.id WHERE m.user_id = #{userId} ORDER BY t.id")
    List<Team> findByUser(@Param("userId") Long userId);

    @Update("UPDATE dwm.team SET name = #{team.name}, description = #{team.description} WHERE id = #{team.id}")
    int update(@Param("team") Team team);

    @Delete("DELETE FROM dwm.team WHERE id = #{id}")
    int delete(@Param("id") Long id);
}
