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
public class ProjectService {

    private final ProjectMapper mapper;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;

    public ProjectService(ProjectMapper mapper, TeamAccessGuard accessGuard, AuditService auditService) {
        this.mapper = mapper;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
    }

    @Transactional
    public Project create(Long teamId, DwmPrincipal principal, String code, String name, String description) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        if (mapper.countByTeamAndCode(teamId, code) > 0) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "团队内项目 code 已存在");
        }
        Project project = new Project();
        project.setTeamId(teamId);
        project.setCode(code);
        project.setName(name);
        project.setDescription(description);
        project.setOwnerId(principal.getUserId());
        mapper.insert(project);
        auditService.record(teamId, "PROJECT_CREATED", "project", String.valueOf(project.getId()),
                "INFO", Map.of("code", code));
        return project;
    }

    public List<Project> list(Long teamId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        return mapper.findByTeam(teamId);
    }

    public Project get(Long teamId, Long projectId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        return requireProject(teamId, projectId);
    }

    @Transactional
    public Project update(Long teamId, Long projectId, String name, String description) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        Project project = requireProject(teamId, projectId);
        project.setName(name);
        project.setDescription(description);
        mapper.update(project);
        auditService.record(teamId, "PROJECT_UPDATED", "project", String.valueOf(projectId),
                "INFO", Map.of());
        return project;
    }

    @Transactional
    public void delete(Long teamId, Long projectId) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireProject(teamId, projectId);
        mapper.delete(projectId);
        auditService.record(teamId, "PROJECT_DELETED", "team", String.valueOf(projectId), "INFO", Map.of());
    }

    public Project requireProject(Long teamId, Long projectId) {
        Project project = mapper.findById(projectId);
        if (project == null || !teamId.equals(project.getTeamId())) {
            throw new com.dwm.common.DwmException(com.dwm.common.ErrorCode.NOT_FOUND, "项目不存在");
        }
        return project;
    }
}
