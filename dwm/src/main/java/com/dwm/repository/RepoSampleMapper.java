package com.dwm.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface RepoSampleMapper {

    @Insert("INSERT INTO dwm.repo_sample(repository_id, connection_id, db_name, table_name, sample, row_count, truncated) "
            + "VALUES(#{sample.repositoryId}, #{sample.connectionId}, #{sample.dbName}, #{sample.tableName}, "
            + "#{sample.sample}, #{sample.rowCount}, #{sample.truncated})")
    @Options(useGeneratedKeys = true, keyProperty = "sample.id", keyColumn = "id")
    int insert(@Param("sample") RepoSample sample);

    @Select("SELECT * FROM dwm.repo_sample WHERE id = #{id}")
    RepoSample findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.repo_sample WHERE repository_id = #{repositoryId} ORDER BY id")
    List<RepoSample> findByRepository(@Param("repositoryId") Long repositoryId);

    @Update("UPDATE dwm.repo_sample SET sample = #{sample.sample}, row_count = #{sample.rowCount}, "
            + "truncated = #{sample.truncated}, refreshed_at = CURRENT_TIMESTAMP WHERE id = #{sample.id}")
    int update(@Param("sample") RepoSample sample);
}
