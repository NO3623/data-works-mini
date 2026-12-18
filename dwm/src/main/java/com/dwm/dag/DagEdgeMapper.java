package com.dwm.dag;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface DagEdgeMapper {

    @Insert("INSERT INTO dwm.dag_edge(dag_id, from_node_id, to_node_id) "
            + "VALUES(#{edge.dagId}, #{edge.fromNodeId}, #{edge.toNodeId})")
    @Options(useGeneratedKeys = true, keyProperty = "edge.id", keyColumn = "id")
    int insert(@Param("edge") DagEdge edge);

    @Select("SELECT * FROM dwm.dag_edge WHERE dag_id = #{dagId} ORDER BY id")
    List<DagEdge> findByDagId(@Param("dagId") Long dagId);

    @Delete("DELETE FROM dwm.dag_edge WHERE dag_id = #{dagId}")
    int deleteByDagId(@Param("dagId") Long dagId);
}
