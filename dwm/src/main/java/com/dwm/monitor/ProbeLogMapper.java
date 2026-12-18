package com.dwm.monitor;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ProbeLogMapper {

    @Insert("INSERT INTO dwm.probe_log(team_id, connection_id, status, latency_ms, error_summary, checked_at) "
            + "VALUES(#{log.teamId}, #{log.connectionId}, #{log.status}, #{log.latencyMs}, "
            + "#{log.errorSummary}, #{log.checkedAt})")
    @Options(useGeneratedKeys = true, keyProperty = "log.id", keyColumn = "id")
    int insert(@Param("log") ProbeLog log);

    @Select("SELECT * FROM dwm.probe_log WHERE connection_id = #{connectionId} "
            + "ORDER BY checked_at DESC, id DESC LIMIT 1")
    ProbeLog findLatestByConnection(@Param("connectionId") Long connectionId);

    @Select("SELECT * FROM dwm.probe_log WHERE team_id = #{teamId} ORDER BY id DESC LIMIT 100")
    List<ProbeLog> findRecentByTeam(@Param("teamId") Long teamId);
}
