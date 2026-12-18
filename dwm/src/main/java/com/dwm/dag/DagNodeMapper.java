package com.dwm.dag;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Delete;

import java.util.List;

@Mapper
public interface DagNodeMapper {

    @Insert("INSERT INTO dwm.dag_node(dag_id, name, node_type, script_id, script_version, sql_text, params, "
            + "priority, topo_seq, order_index, connection_id) "
            + "VALUES(#{node.dagId}, #{node.name}, #{node.nodeType}, #{node.scriptId}, #{node.scriptVersion}, "
            + "#{node.sqlText}, #{node.params}, #{node.priority}, #{node.topoSeq}, #{node.orderIndex}, "
            + "#{node.connectionId})")
    @Options(useGeneratedKeys = true, keyProperty = "node.id", keyColumn = "id")
    int insert(@Param("node") DagNode node);

    @Select("SELECT * FROM dwm.dag_node WHERE dag_id = #{dagId} ORDER BY topo_seq, order_index, id")
    List<DagNode> findByDagId(@Param("dagId") Long dagId);

    @Select("SELECT * FROM dwm.dag_node WHERE id = #{id}")
    DagNode findById(@Param("id") Long id);

    @Delete("DELETE FROM dwm.dag_node WHERE dag_id = #{dagId}")
    int deleteByDagId(@Param("dagId") Long dagId);
}
