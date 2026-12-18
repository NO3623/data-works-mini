package com.dwm.project;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.TeamRole;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class DesignDocService {

    private final DesignDocMapper docMapper;
    private final DesignDocVersionMapper versionMapper;
    private final ProjectService projectService;
    private final RequirementMapper requirementMapper;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;

    public DesignDocService(DesignDocMapper docMapper,
                            DesignDocVersionMapper versionMapper,
                            ProjectService projectService,
                            RequirementMapper requirementMapper,
                            TeamAccessGuard accessGuard,
                            AuditService auditService) {
        this.docMapper = docMapper;
        this.versionMapper = versionMapper;
        this.projectService = projectService;
        this.requirementMapper = requirementMapper;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
    }

    @Transactional
    public DesignDoc create(Long teamId, Long projectId, DwmPrincipal principal,
                            Long requirementId, String title, String docType, String status, String content) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        projectService.get(teamId, projectId);
        validateRequirement(projectId, requirementId);

        DesignDoc doc = new DesignDoc();
        doc.setProjectId(projectId);
        doc.setRequirementId(requirementId);
        doc.setTitle(title);
        doc.setDocType(docType);
        doc.setStatus(status == null ? "DRAFT" : status);
        doc.setOwnerId(principal.getUserId());
        doc.setLatestVersionNo(1);
        docMapper.insert(doc);
        addVersion(doc, content, principal.getUserId(), 1);

        auditService.record(teamId, "DESIGN_DOC_CREATED", "design_doc",
                String.valueOf(doc.getId()), "INFO", Map.of("title", title));
        return doc;
    }

    public List<DesignDoc> list(Long teamId, Long projectId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        projectService.get(teamId, projectId);
        return docMapper.findByProject(projectId);
    }

    public DesignDoc get(Long teamId, Long projectId, Long docId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        projectService.get(teamId, projectId);
        return requireDoc(projectId, docId);
    }

    @Transactional
    public DesignDocVersion saveVersion(Long teamId, Long projectId, Long docId,
                                        DwmPrincipal principal, String content) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        projectService.get(teamId, projectId);
        DesignDoc doc = requireDoc(projectId, docId);
        DesignDocVersion version = addVersion(doc, content, principal.getUserId(), doc.getLatestVersionNo() + 1);
        auditService.record(teamId, "DESIGN_DOC_VERSION_SAVED", "design_doc",
                String.valueOf(docId), "INFO", Map.of("versionNo", version.getVersionNo()));
        return version;
    }

    public DesignDocVersion getVersion(Long teamId, Long projectId, Long docId, int versionNo) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        projectService.get(teamId, projectId);
        DesignDoc doc = requireDoc(projectId, docId);
        DesignDocVersion version = versionMapper.find(docId, versionNo);
        if (version == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "设计文档版本不存在");
        }
        return version;
    }

    @Transactional
    public DesignDocVersion rollback(Long teamId, Long projectId, Long docId,
                                     DwmPrincipal principal, int versionNo) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        projectService.get(teamId, projectId);
        DesignDoc doc = requireDoc(projectId, docId);
        DesignDocVersion source = versionMapper.find(docId, versionNo);
        if (source == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "设计文档版本不存在");
        }
        DesignDocVersion rollback = addVersion(doc, source.getContent(), principal.getUserId(),
                doc.getLatestVersionNo() + 1);
        auditService.record(teamId, "DESIGN_DOC_ROLLBACK", "design_doc",
                String.valueOf(docId), "INFO", Map.of("fromVersion", versionNo,
                "newVersion", rollback.getVersionNo()));
        return rollback;
    }

    private DesignDocVersion addVersion(DesignDoc doc, String content, Long createdBy, int versionNo) {
        DesignDocVersion version = new DesignDocVersion();
        version.setDesignDocId(doc.getId());
        version.setVersionNo(versionNo);
        version.setContent(content);
        version.setContentFormat("MARKDOWN");
        version.setCreatedBy(createdBy);
        versionMapper.insert(version);
        doc.setLatestVersionNo(versionNo);
        docMapper.updateLatestVersion(doc.getId(), versionNo);
        return version;
    }

    private void validateRequirement(Long projectId, Long requirementId) {
        if (requirementId == null) {
            return;
        }
        Requirement requirement = requirementMapper.findById(requirementId);
        if (requirement == null || !projectId.equals(requirement.getProjectId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "需求不存在");
        }
    }

    private DesignDoc requireDoc(Long projectId, Long docId) {
        DesignDoc doc = docMapper.findById(docId);
        if (doc == null || !projectId.equals(doc.getProjectId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "设计文档不存在");
        }
        return doc;
    }
}
