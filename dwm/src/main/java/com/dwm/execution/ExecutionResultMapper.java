package com.dwm.execution;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ExecutionResultMapper {

    @Insert("INSERT INTO dwm.execution_result(task_id, \"columns\", rows, truncated, row_limit, byte_limit) "
            + "VALUES(#{result.taskId}, #{result.columns}, #{result.rows}, #{result.truncated}, #{result.rowLimit}, #{result.byteLimit})")
    @Options(useGeneratedKeys = true, keyProperty = "result.id", keyColumn = "id")
    int insert(@Param("result") ExecutionResult result);

    @Select("SELECT * FROM dwm.execution_result WHERE task_id = #{taskId}")
    ExecutionResult findByTaskId(@Param("taskId") Long taskId);

    @Delete("DELETE FROM dwm.execution_result WHERE task_id = #{taskId}")
    int deleteByTaskId(@Param("taskId") Long taskId);
}
