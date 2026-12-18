package com.dwm.dag;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface DagRunNodeMapper {

    @Insert("INSERT INTO dwm.dag_run_node(dag_run_id, node_id, status, attempt, task_id, topo_seq, priority, "
            + "queued_at, started_at, finished_at, error, skip_reason, created_by) "
            + "VALUES(#{node.dagRunId}, #{node.nodeId}, #{node.status}, #{node.attempt}, #{node.taskId}, "
            + "#{node.topoSeq}, #{node.priority}, #{node.queuedAt}, #{node.startedAt}, #{node.finishedAt}, "
            + "#{node.error}, #{node.skipReason}, #{node.createdBy})")
    @Options(useGeneratedKeys = true, keyProperty = "node.id", keyColumn = "id")
    int insert(@Param("node") DagRunNode node);

    @Select("SELECT * FROM dwm.dag_run_node WHERE dag_run_id = #{dagRunId} ORDER BY topo_seq, node_id, id")
    List<DagRunNode> findByRunId(@Param("dagRunId") Long dagRunId);

    @Select("SELECT * FROM dwm.dag_run_node WHERE id = #{id}")
    DagRunNode findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.dag_run_node WHERE dag_run_id = #{dagRunId} AND node_id = #{nodeId} "
            + "ORDER BY attempt DESC, id DESC")
    List<DagRunNode> findByRunAndNode(@Param("dagRunId") Long dagRunId, @Param("nodeId") Long nodeId);

    @Update("UPDATE dwm.dag_run_node SET status = #{node.status}, attempt = #{node.attempt}, task_id = #{node.taskId}, "
            + "queued_at = #{node.queuedAt}, started_at = #{node.startedAt}, finished_at = #{node.finishedAt}, "
            + "error = #{node.error}, skip_reason = #{node.skipReason}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{node.id}")
    int update(@Param("node") DagRunNode node);

    @Select("SELECT * FROM dwm.dag_run_node WHERE task_id = #{taskId}")
    List<DagRunNode> findByTaskId(@Param("taskId") Long taskId);
}
