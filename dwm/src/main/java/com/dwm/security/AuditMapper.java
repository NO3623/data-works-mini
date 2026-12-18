package com.dwm.security;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AuditMapper {

    @Insert("INSERT INTO dwm.audit_log(team_id, actor_id, action, resource_type, resource_id, severity, detail, client_ip) "
            + "VALUES(#{teamId}, #{actorId}, #{action}, #{resourceType}, #{resourceId}, #{severity}, #{detail}, #{clientIp})")
    int insert(@Param("teamId") Long teamId,
               @Param("actorId") Long actorId,
               @Param("action") String action,
               @Param("resourceType") String resourceType,
               @Param("resourceId") String resourceId,
               @Param("severity") String severity,
               @Param("detail") String detail,
               @Param("clientIp") String clientIp);

    @Select("SELECT COUNT(*) FROM dwm.audit_log WHERE action = #{action}")
    long countByAction(@Param("action") String action);

    @Select("SELECT COUNT(*) FROM dwm.audit_log WHERE team_id = #{teamId} AND action = #{action}")
    long countByTeamAndAction(@Param("teamId") Long teamId, @Param("action") String action);
}
