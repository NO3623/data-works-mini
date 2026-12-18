package com.dwm.repository;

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
@RequestMapping("/teams/{teamId}/projects/{projectId}/repositories")
public class RepositoryController {

    private final RepositoryService repositoryService;

    public RepositoryController(RepositoryService repositoryService) {
        this.repositoryService = repositoryService;
    }

    @PostMapping
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Repository> create(Authentication authentication,
                                          @PathVariable Long teamId,
                                          @PathVariable Long projectId,
                                          @Valid @RequestBody RepositoryRequests.CreateRepositoryRequest request) {
        return ApiResponse.ok(repositoryService.create(teamId, projectId, principal(authentication),
                request.name(), request.description(), request.defaultConnectionId(), request.layout()));
    }

    @GetMapping
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<Repository>> list(@PathVariable Long teamId, @PathVariable Long projectId) {
        return ApiResponse.ok(repositoryService.list(teamId, projectId));
    }

    @GetMapping("/{repositoryId}")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<Repository> get(@PathVariable Long teamId,
                                       @PathVariable Long projectId,
                                       @PathVariable Long repositoryId) {
        return ApiResponse.ok(repositoryService.get(teamId, projectId, repositoryId));
    }

    @PatchMapping("/{repositoryId}")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<Repository> update(
            @PathVariable Long teamId,
            @PathVariable Long projectId,
            @PathVariable Long repositoryId,
            @Valid @RequestBody RepositoryRequests.UpdateRepositoryRequest request) {
        return ApiResponse.ok(repositoryService.update(teamId, projectId, repositoryId,
                request.name(), request.description(), request.defaultConnectionId(), request.layout()));
    }

    @DeleteMapping("/{repositoryId}")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<Void> delete(@PathVariable Long teamId,
                                    @PathVariable Long projectId,
                                    @PathVariable Long repositoryId) {
        repositoryService.delete(teamId, projectId, repositoryId);
        return ApiResponse.ok(null);
    }

    @DeleteMapping("/{repositoryId}/force")
    @RequireTeamRole(TeamRole.OWNER)
    public ApiResponse<Void> forceDelete(@PathVariable Long teamId,
                                         @PathVariable Long projectId,
                                         @PathVariable Long repositoryId) {
        repositoryService.forceDelete(teamId, projectId, repositoryId);
        return ApiResponse.ok(null);
    }

    @PostMapping("/{repositoryId}/restore")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<Void> restore(@PathVariable Long teamId,
                                     @PathVariable Long projectId,
                                     @PathVariable Long repositoryId) {
        repositoryService.restore(teamId, projectId, repositoryId);
        return ApiResponse.ok(null);
    }

    @PostMapping("/{repositoryId}/copy")
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Repository> copy(Authentication authentication,
                                        @PathVariable Long teamId,
                                        @PathVariable Long repositoryId,
                                        @Valid @RequestBody RepositoryRequests.CopyRepositoryRequest request) {
        return ApiResponse.ok(repositoryService.copy(teamId, repositoryId, principal(authentication),
                request.targetProjectId(), request.name()));
    }

    private static DwmPrincipal principal(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new com.dwm.common.DwmException(com.dwm.common.ErrorCode.UNAUTHORIZED, "未认证");
        }
        return principal;
    }
}
