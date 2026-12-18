package com.dwm.project;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ApiResponse;
import com.dwm.security.RequireTeamRole;
import com.dwm.team.TeamRole;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/teams/{teamId}/projects")
public class ProjectController {

    private final ProjectService projectService;

    public ProjectController(ProjectService projectService) {
        this.projectService = projectService;
    }

    @PostMapping
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Project> create(Authentication authentication,
                                       @PathVariable Long teamId,
                                       @Valid @RequestBody ProjectRequests.CreateProjectRequest request) {
        return ApiResponse.ok(projectService.create(teamId, principal(authentication),
                request.code(), request.name(), request.description()));
    }

    @GetMapping
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<Project>> list(@PathVariable Long teamId) {
        return ApiResponse.ok(projectService.list(teamId));
    }

    @GetMapping("/{projectId}")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<Project> get(@PathVariable Long teamId, @PathVariable Long projectId) {
        return ApiResponse.ok(projectService.get(teamId, projectId));
    }

    @PatchMapping("/{projectId}")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<Project> update(@PathVariable Long teamId,
                                       @PathVariable Long projectId,
                                       @Valid @RequestBody ProjectRequests.UpdateProjectRequest request) {
        return ApiResponse.ok(projectService.update(teamId, projectId, request.name(), request.description()));
    }

    @DeleteMapping("/{projectId}")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<Void> delete(@PathVariable Long teamId, @PathVariable Long projectId) {
        projectService.delete(teamId, projectId);
        return ApiResponse.ok(null);
    }

    static DwmPrincipal principal(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new com.dwm.common.DwmException(com.dwm.common.ErrorCode.UNAUTHORIZED, "未认证");
        }
        return principal;
    }
}
