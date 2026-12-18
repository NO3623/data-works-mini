package com.dwm.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface RepoTableMetaMapper {

    @Insert("INSERT INTO dwm.repo_table_meta(repository_id, connection_id, db_name, table_name, \"columns\", ddl, partitions) "
            + "VALUES(#{meta.repositoryId}, #{meta.connectionId}, #{meta.dbName}, #{meta.tableName}, "
            + "#{meta.columns}, #{meta.ddl}, #{meta.partitions})")
    @Options(useGeneratedKeys = true, keyProperty = "meta.id", keyColumn = "id")
    int insert(@Param("meta") RepoTableMeta meta);

    @Select("SELECT * FROM dwm.repo_table_meta WHERE id = #{id}")
    RepoTableMeta findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.repo_table_meta WHERE repository_id = #{repositoryId} ORDER BY id")
    List<RepoTableMeta> findByRepository(@Param("repositoryId") Long repositoryId);

    @Update("UPDATE dwm.repo_table_meta SET \"columns\" = #{meta.columns}, ddl = #{meta.ddl}, "
            + "partitions = #{meta.partitions}, refreshed_at = CURRENT_TIMESTAMP WHERE id = #{meta.id}")
    int update(@Param("meta") RepoTableMeta meta);
}
