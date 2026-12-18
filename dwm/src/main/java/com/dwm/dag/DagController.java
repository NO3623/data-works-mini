package com.dwm.dag;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ApiResponse;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class DagController {

    private final DagDefinitionService definitionService;

    public DagController(DagDefinitionService definitionService) {
        this.definitionService = definitionService;
    }

    @PostMapping({"/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags",
            "/teams/{teamId}/repositories/{repositoryId}/dags"})
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DagViews.DagView> create(Authentication authentication,
                                                @PathVariable Long teamId,
                                                @PathVariable(name = "projectId", required = false) Long projectId,
                                                @PathVariable Long repositoryId,
                                                @Valid @RequestBody DagRequests.SaveDagRequest request) {
        return ApiResponse.ok(definitionService.create(teamId, projectId, repositoryId,
                principal(authentication), request));
    }

    @GetMapping({"/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags",
            "/teams/{teamId}/repositories/{repositoryId}/dags"})
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<DagViews.DagView>> list(@PathVariable Long teamId,
                                                    @PathVariable(name = "projectId", required = false) Long projectId,
                                                    @PathVariable Long repositoryId) {
        return ApiResponse.ok(definitionService.list(teamId, projectId, repositoryId));
    }

    @GetMapping({"/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags/{dagId}",
            "/teams/{teamId}/repositories/{repositoryId}/dags/{dagId}"})
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<DagViews.DagView> get(@PathVariable Long teamId,
                                             @PathVariable(name = "projectId", required = false) Long projectId,
                                             @PathVariable Long repositoryId,
                                             @PathVariable Long dagId) {
        return ApiResponse.ok(definitionService.get(teamId, projectId, repositoryId, dagId));
    }

    @PutMapping({"/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags/{dagId}",
            "/teams/{teamId}/repositories/{repositoryId}/dags/{dagId}"})
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<DagViews.DagView> update(Authentication authentication,
                                                @PathVariable Long teamId,
                                                @PathVariable(name = "projectId", required = false) Long projectId,
                                                @PathVariable Long repositoryId,
                                                @PathVariable Long dagId,
                                                @Valid @RequestBody DagRequests.SaveDagRequest request) {
        return ApiResponse.ok(definitionService.update(teamId, projectId, repositoryId, dagId,
                principal(authentication), request));
    }

    @PatchMapping({"/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags/{dagId}",
            "/teams/{teamId}/repositories/{repositoryId}/dags/{dagId}"})
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<DagViews.DagView> patch(Authentication authentication,
                                               @PathVariable Long teamId,
                                               @PathVariable(name = "projectId", required = false) Long projectId,
                                               @PathVariable Long repositoryId,
                                               @PathVariable Long dagId,
                                               @Valid @RequestBody DagRequests.PatchDagRequest request) {
        return ApiResponse.ok(definitionService.patch(teamId, projectId, repositoryId, dagId,
                principal(authentication), request));
    }

    @DeleteMapping({"/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags/{dagId}",
            "/teams/{teamId}/repositories/{repositoryId}/dags/{dagId}"})
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<Void> delete(Authentication authentication,
                                    @PathVariable Long teamId,
                                    @PathVariable(name = "projectId", required = false) Long projectId,
                                    @PathVariable Long repositoryId,
                                    @PathVariable Long dagId) {
        definitionService.delete(teamId, projectId, repositoryId, dagId, principal(authentication));
        return ApiResponse.ok(null);
    }

    private static DwmPrincipal principal(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new DwmException(ErrorCode.UNAUTHORIZED, "未认证");
        }
        return principal;
    }
}
