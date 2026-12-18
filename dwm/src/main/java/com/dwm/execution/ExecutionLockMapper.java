package com.dwm.execution;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface ExecutionLockMapper {

    @Insert(value = "INSERT INTO dwm.execution_lock_gate(lock_key, created_at, updated_at) "
            + "VALUES(#{key}, #{now}, #{now}) ON CONFLICT (lock_key) DO NOTHING",
            databaseId = "postgresql")
    @Insert(value = "MERGE INTO dwm.execution_lock_gate(lock_key, created_at, updated_at) "
            + "KEY(lock_key) VALUES(#{key}, #{now}, #{now})", databaseId = "h2")
    int insertGate(@Param("key") String key, @Param("now") Instant now);

    @Select("SELECT lock_key FROM dwm.execution_lock_gate WHERE lock_key = #{key} FOR UPDATE")
    String lockGateForUpdate(@Param("key") String key);

    @Insert("INSERT INTO dwm.execution_lock(lock_key, mode, holder, acquired_at, heartbeat_at, expires_at) "
            + "VALUES(#{lockKey}, #{mode}, #{holder}, #{now}, #{now}, #{expiresAt})")
    int insert(@Param("lockKey") String lockKey,
               @Param("mode") String mode,
               @Param("holder") Long holder,
               @Param("now") Instant now,
               @Param("expiresAt") Instant expiresAt);

    @Select("SELECT COUNT(*) FROM dwm.execution_lock "
            + "WHERE holder <> 0 AND holder <> #{holder} "
            + "AND (lock_key = #{key} OR lock_key LIKE #{key} || ':%' OR #{key} LIKE lock_key || ':%')")
    int countAnyConflicts(@Param("key") String key, @Param("holder") Long holder);

    @Select("SELECT COUNT(*) FROM dwm.execution_lock "
            + "WHERE holder <> 0 AND holder <> #{holder} AND mode = 'WRITE' "
            + "AND (lock_key = #{key} OR lock_key LIKE #{key} || ':%' OR #{key} LIKE lock_key || ':%')")
    int countWriteConflicts(@Param("key") String key, @Param("holder") Long holder);

    @Select("SELECT COUNT(*) FROM dwm.execution_lock "
            + "WHERE holder <> 0 AND holder <> #{holder} AND LOWER(lock_key) <> 'global:write'")
    int countTableLocks(@Param("holder") Long holder);

    @Select("SELECT COUNT(*) FROM dwm.execution_lock "
            + "WHERE holder <> 0 AND holder <> #{holder} AND LOWER(lock_key) = 'global:write'")
    int countGlobalWriteLocks(@Param("holder") Long holder);

    @Select("SELECT * FROM dwm.execution_lock WHERE holder = #{holder} AND holder <> 0")
    List<ExecutionLock> findByHolder(@Param("holder") Long holder);

    @Delete("DELETE FROM dwm.execution_lock WHERE holder = #{holder} AND holder <> 0")
    int deleteByHolder(@Param("holder") Long holder);

    @Update("UPDATE dwm.execution_lock SET heartbeat_at = #{now}, expires_at = #{expiresAt} "
            + "WHERE holder = #{holder} AND holder <> 0")
    int heartbeat(@Param("holder") Long holder, @Param("now") Instant now, @Param("expiresAt") Instant expiresAt);

    @Update("UPDATE dwm.execution_lock SET heartbeat_at = #{now}, expires_at = #{expiresAt} WHERE holder <> 0")
    int heartbeatAll(@Param("now") Instant now, @Param("expiresAt") Instant expiresAt);

    @Delete("DELETE FROM dwm.execution_lock WHERE holder <> 0 AND expires_at < #{now}")
    int deleteExpired(@Param("now") Instant now);

    @Delete("DELETE FROM dwm.execution_lock WHERE holder <> 0")
    int deleteAll();
}
