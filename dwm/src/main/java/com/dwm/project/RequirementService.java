package com.dwm.project;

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
public class RequirementService {

    private final RequirementMapper mapper;
    private final ProjectService projectService;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;

    public RequirementService(RequirementMapper mapper,
                              ProjectService projectService,
                              TeamAccessGuard accessGuard,
                              AuditService auditService) {
        this.mapper = mapper;
        this.projectService = projectService;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
    }

    @Transactional
    public Requirement create(Long teamId, Long projectId, String code, String title,
                              String description, String status, Long ownerId) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        projectService.get(teamId, projectId);
        if (mapper.countByProjectAndCode(projectId, code) > 0) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "项目内需求 code 已存在");
        }
        Requirement requirement = new Requirement();
        requirement.setProjectId(projectId);
        requirement.setCode(code);
        requirement.setTitle(title);
        requirement.setDescription(description);
        requirement.setStatus(status == null ? "OPEN" : status);
        requirement.setOwnerId(ownerId);
        mapper.insert(requirement);
        auditService.record(teamId, "REQUIREMENT_CREATED", "requirement",
                String.valueOf(requirement.getId()), "INFO", Map.of("code", code));
        return requirement;
    }

    public List<Requirement> list(Long teamId, Long projectId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        projectService.get(teamId, projectId);
        return mapper.findByProject(projectId);
    }

    public Requirement get(Long teamId, Long projectId, Long requirementId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        projectService.get(teamId, projectId);
        return requireRequirement(projectId, requirementId);
    }

    @Transactional
    public Requirement update(Long teamId, Long projectId, Long requirementId,
                              String title, String description, String status) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        projectService.get(teamId, projectId);
        Requirement requirement = requireRequirement(projectId, requirementId);
        requirement.setTitle(title);
        requirement.setDescription(description);
        requirement.setStatus(status == null ? requirement.getStatus() : status);
        mapper.update(requirement);
        auditService.record(teamId, "REQUIREMENT_UPDATED", "requirement",
                String.valueOf(requirementId), "INFO", Map.of());
        return requirement;
    }

    @Transactional
    public void delete(Long teamId, Long projectId, Long requirementId) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        projectService.get(teamId, projectId);
        requireRequirement(projectId, requirementId);
        mapper.delete(requirementId);
        auditService.record(teamId, "REQUIREMENT_DELETED", "requirement",
                String.valueOf(requirementId), "INFO", Map.of());
    }

    private Requirement requireRequirement(Long projectId, Long requirementId) {
        Requirement requirement = mapper.findById(requirementId);
        if (requirement == null || !projectId.equals(requirement.getProjectId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "需求不存在");
        }
        return requirement;
    }
}
