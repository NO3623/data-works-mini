package com.dwm.connection;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ClusterConnectionMapper {

    @Insert("INSERT INTO dwm.cluster_connection(team_id, name, jdbc_url, cluster_ref, username, password_enc, "
            + "key_version, extra_params, enabled, max_concurrency, created_by, updated_by) "
            + "VALUES(#{connection.teamId}, #{connection.name}, #{connection.jdbcUrl}, #{connection.clusterRef}, "
            + "#{connection.username}, #{connection.passwordEnc}, #{connection.keyVersion}, #{connection.extraParams}, "
            + "#{connection.enabled}, #{connection.maxConcurrency}, #{connection.createdBy}, #{connection.updatedBy})")
    @Options(useGeneratedKeys = true, keyProperty = "connection.id", keyColumn = "id")
    int insert(@Param("connection") ClusterConnection connection);

    @Select("SELECT * FROM dwm.cluster_connection WHERE id = #{id}")
    ClusterConnection findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.cluster_connection WHERE team_id = #{teamId} ORDER BY id")
    List<ClusterConnection> findByTeam(@Param("teamId") Long teamId);

    @Select("SELECT * FROM dwm.cluster_connection ORDER BY id")
    List<ClusterConnection> findAll();

    @Select("SELECT * FROM dwm.cluster_connection WHERE key_version < #{targetVersion}")
    List<ClusterConnection> findByKeyVersionLessThan(@Param("targetVersion") int targetVersion);

    @Select("SELECT COUNT(*) FROM dwm.cluster_connection WHERE team_id = #{teamId} AND name = #{name}")
    int countByTeamAndName(@Param("teamId") Long teamId, @Param("name") String name);

    @Select("SELECT COUNT(*) FROM dwm.cluster_connection WHERE team_id = #{teamId} AND name = #{name} AND id <> #{excludeId}")
    int countByTeamAndNameExcluding(@Param("teamId") Long teamId,
                                    @Param("name") String name,
                                    @Param("excludeId") Long excludeId);

    @Update("UPDATE dwm.cluster_connection SET name = #{connection.name}, jdbc_url = #{connection.jdbcUrl}, "
            + "cluster_ref = #{connection.clusterRef}, username = #{connection.username}, "
            + "extra_params = #{connection.extraParams}, enabled = #{connection.enabled}, "
            + "max_concurrency = #{connection.maxConcurrency}, updated_by = #{connection.updatedBy} "
            + "WHERE id = #{connection.id}")
    int update(@Param("connection") ClusterConnection connection);

    @Update("UPDATE dwm.cluster_connection SET password_enc = #{passwordEnc}, key_version = #{keyVersion} WHERE id = #{id}")
    int updateCredentials(@Param("id") Long id,
                          @Param("passwordEnc") String passwordEnc,
                          @Param("keyVersion") int keyVersion);

    @Delete("DELETE FROM dwm.cluster_connection WHERE id = #{id}")
    int delete(@Param("id") Long id);
}
