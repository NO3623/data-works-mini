package com.dwm.project;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface DesignDocVersionMapper {

    @Insert("INSERT INTO dwm.design_doc_version(design_doc_id, version_no, content, content_format, created_by) "
            + "VALUES(#{version.designDocId}, #{version.versionNo}, #{version.content}, #{version.contentFormat}, #{version.createdBy})")
    @Options(useGeneratedKeys = true, keyProperty = "version.id", keyColumn = "id")
    int insert(@Param("version") DesignDocVersion version);

    @Select("SELECT * FROM dwm.design_doc_version WHERE design_doc_id = #{docId} AND version_no = #{versionNo}")
    DesignDocVersion find(@Param("docId") Long docId, @Param("versionNo") int versionNo);

    @Select("SELECT * FROM dwm.design_doc_version WHERE design_doc_id = #{docId} ORDER BY version_no")
    List<DesignDocVersion> findByDoc(@Param("docId") Long docId);
}
