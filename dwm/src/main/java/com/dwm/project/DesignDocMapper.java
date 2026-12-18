package com.dwm.project;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface DesignDocMapper {

    @Insert("INSERT INTO dwm.design_doc(project_id, requirement_id, title, doc_type, status, owner_id, latest_version_no) "
            + "VALUES(#{doc.projectId}, #{doc.requirementId}, #{doc.title}, #{doc.docType}, #{doc.status}, "
            + "#{doc.ownerId}, #{doc.latestVersionNo})")
    @Options(useGeneratedKeys = true, keyProperty = "doc.id", keyColumn = "id")
    int insert(@Param("doc") DesignDoc doc);

    @Select("SELECT * FROM dwm.design_doc WHERE id = #{id}")
    DesignDoc findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.design_doc WHERE project_id = #{projectId} ORDER BY id")
    List<DesignDoc> findByProject(@Param("projectId") Long projectId);

    @Update("UPDATE dwm.design_doc SET title = #{doc.title}, status = #{doc.status}, "
            + "requirement_id = #{doc.requirementId}, latest_version_no = #{doc.latestVersionNo} WHERE id = #{doc.id}")
    int update(@Param("doc") DesignDoc doc);

    @Update("UPDATE dwm.design_doc SET latest_version_no = #{versionNo} WHERE id = #{docId}")
    int updateLatestVersion(@Param("docId") Long docId, @Param("versionNo") int versionNo);
}
