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
public interface TeamMemberMapper {

    @Insert("INSERT INTO dwm.team_member(team_id, user_id, team_role) VALUES(#{member.teamId}, #{member.userId}, #{member.teamRole})")
    @Options(useGeneratedKeys = true, keyProperty = "member.id", keyColumn = "id")
    int insert(@Param("member") TeamMember member);

    @Select("SELECT team_role FROM dwm.team_member WHERE team_id = #{teamId} AND user_id = #{userId}")
    String findRole(@Param("teamId") Long teamId, @Param("userId") Long userId);

    @Select("SELECT COUNT(*) FROM dwm.team_member WHERE team_id = #{teamId} AND user_id = #{userId}")
    int countByTeamAndUser(@Param("teamId") Long teamId, @Param("userId") Long userId);

    @Select("SELECT COUNT(*) FROM dwm.team_member WHERE team_id = #{teamId} AND team_role = 'ADMIN'")
    int countAdmins(@Param("teamId") Long teamId);

    @Select("SELECT m.id, m.team_id, m.user_id, m.team_role, u.username AS username, u.display_name AS nickname "
            + "FROM dwm.team_member m JOIN dwm.sys_user u ON u.id = m.user_id "
            + "WHERE m.team_id = #{teamId} ORDER BY m.id")
    List<TeamMember> findByTeam(@Param("teamId") Long teamId);

    @Select("SELECT * FROM dwm.team_member WHERE user_id = #{userId} ORDER BY id")
    List<TeamMember> findByUser(@Param("userId") Long userId);

    @Update("UPDATE dwm.team_member SET team_role = #{teamRole} WHERE team_id = #{teamId} AND user_id = #{userId}")
    int updateRole(@Param("teamId") Long teamId,
                   @Param("userId") Long userId,
                   @Param("teamRole") String teamRole);

    @Delete("DELETE FROM dwm.team_member WHERE team_id = #{teamId} AND user_id = #{userId}")
    int delete(@Param("teamId") Long teamId, @Param("userId") Long userId);

    @Delete("DELETE FROM dwm.team_member WHERE team_id = #{teamId}")
    int deleteByTeam(@Param("teamId") Long teamId);
}
