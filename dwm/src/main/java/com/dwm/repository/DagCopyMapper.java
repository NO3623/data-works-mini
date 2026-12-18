package com.dwm.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface DagCopyMapper {

    @Select("SELECT id, repository_id, team_id, name, version, enabled, failure_policy, timeout_sec, max_parallel "
            + "FROM dwm.dag WHERE repository_id = #{repositoryId}")
    List<Map<String, Object>> findByRepository(@Param("repositoryId") Long repositoryId);

    @Insert("INSERT INTO dwm.dag(repository_id, team_id, name, version, enabled, failure_policy, timeout_sec, max_parallel) "
            + "VALUES(#{repositoryId}, #{teamId}, #{name}, #{version}, #{enabled}, #{failurePolicy}, #{timeoutSec}, #{maxParallel})")
    @Options(useGeneratedKeys = true, keyProperty = "holder.id", keyColumn = "id")
    int insertDag(@Param("repositoryId") Long repositoryId,
                  @Param("teamId") Long teamId,
                  @Param("name") String name,
                  @Param("version") int version,
                  @Param("enabled") boolean enabled,
                  @Param("failurePolicy") String failurePolicy,
                  @Param("timeoutSec") Integer timeoutSec,
                  @Param("maxParallel") int maxParallel,
                  @Param("holder") GeneratedKey holder);

    @Select("SELECT * FROM dwm.dag_node WHERE dag_id = #{dagId} ORDER BY topo_seq, order_index, id")
    List<Map<String, Object>> findNodes(@Param("dagId") Long dagId);

    @Insert("INSERT INTO dwm.dag_node(dag_id, name, node_type, script_id, sql_text, params, priority, topo_seq, order_index) "
            + "VALUES(#{dagId}, #{name}, #{nodeType}, #{scriptId}, #{sqlText}, #{params}, #{priority}, #{topoSeq}, #{orderIndex})")
    @Options(useGeneratedKeys = true, keyProperty = "holder.id", keyColumn = "id")
    int insertNode(@Param("dagId") Long dagId,
                   @Param("name") String name,
                   @Param("nodeType") String nodeType,
                   @Param("scriptId") Long scriptId,
                   @Param("sqlText") String sqlText,
                   @Param("params") String params,
                   @Param("priority") int priority,
                   @Param("topoSeq") int topoSeq,
                   @Param("orderIndex") int orderIndex,
                   @Param("holder") GeneratedKey holder);

    @Select("SELECT from_node_id, to_node_id FROM dwm.dag_edge WHERE dag_id = #{dagId}")
    List<Map<String, Object>> findEdges(@Param("dagId") Long dagId);

    @Insert("INSERT INTO dwm.dag_edge(dag_id, from_node_id, to_node_id) VALUES(#{dagId}, #{fromNodeId}, #{toNodeId})")
    int insertEdge(@Param("dagId") Long dagId,
                   @Param("fromNodeId") Long fromNodeId,
                   @Param("toNodeId") Long toNodeId);
}
