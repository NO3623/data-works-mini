package com.dwm.repository;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ApiResponse;
import com.dwm.security.RequireTeamRole;
import com.dwm.team.TeamRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/scripts")
public class HqlScriptController {

    private final HqlScriptService scriptService;

    public HqlScriptController(HqlScriptService scriptService) {
        this.scriptService = scriptService;
    }

    @PostMapping
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<HqlScript> create(Authentication authentication,
                                         @PathVariable Long teamId,
                                         @PathVariable Long projectId,
                                         @PathVariable Long repositoryId,
                                         @Valid @RequestBody CreateScriptRequest request) {
        return ApiResponse.ok(scriptService.create(teamId, projectId, repositoryId,
                principal(authentication), request.name(), request.description(), request.defaultDb(),
                request.timeoutSec(), request.enabled(), request.content()));
    }

    @GetMapping
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<HqlScript>> list(@PathVariable Long teamId,
                                             @PathVariable Long projectId,
                                             @PathVariable Long repositoryId) {
        return ApiResponse.ok(scriptService.list(teamId, projectId, repositoryId));
    }

    @GetMapping("/{scriptId}")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<HqlScript> get(@PathVariable Long teamId,
                                      @PathVariable Long projectId,
                                      @PathVariable Long repositoryId,
                                      @PathVariable Long scriptId) {
        return ApiResponse.ok(scriptService.get(teamId, projectId, repositoryId, scriptId));
    }

    @PatchMapping("/{scriptId}")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<HqlScript> update(@PathVariable Long teamId,
                                         @PathVariable Long projectId,
                                         @PathVariable Long repositoryId,
                                         @PathVariable Long scriptId,
                                         @Valid @RequestBody UpdateScriptRequest request) {
        return ApiResponse.ok(scriptService.update(teamId, projectId, repositoryId, scriptId,
                request.name(), request.description(), request.defaultDb(),
                request.timeoutSec(), request.enabled()));
    }

    @PostMapping("/{scriptId}/versions")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<HqlScriptVersion> saveVersion(Authentication authentication,
                                                     @PathVariable Long teamId,
                                                     @PathVariable Long projectId,
                                                     @PathVariable Long repositoryId,
                                                     @PathVariable Long scriptId,
                                                     @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(scriptService.saveVersion(teamId, projectId, repositoryId, scriptId,
                principal(authentication), request.content()));
    }

    @GetMapping("/{scriptId}/versions/{versionNo}")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<HqlScriptVersion> getVersion(@PathVariable Long teamId,
                                                    @PathVariable Long projectId,
                                                    @PathVariable Long repositoryId,
                                                    @PathVariable Long scriptId,
                                                    @PathVariable int versionNo) {
        return ApiResponse.ok(scriptService.getVersion(teamId, projectId, repositoryId, scriptId, versionNo));
    }

    @GetMapping("/{scriptId}/diff")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<HqlScriptService.ScriptDiff> diff(@PathVariable Long teamId,
                                                         @PathVariable Long projectId,
                                                         @PathVariable Long repositoryId,
                                                         @PathVariable Long scriptId,
                                                         @RequestParam int from,
                                                         @RequestParam int to) {
        return ApiResponse.ok(scriptService.diff(teamId, projectId, repositoryId, scriptId, from, to));
    }

    @PostMapping("/{scriptId}/rollback")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<HqlScriptVersion> rollback(Authentication authentication,
                                                  @PathVariable Long teamId,
                                                  @PathVariable Long projectId,
                                                  @PathVariable Long repositoryId,
                                                  @PathVariable Long scriptId,
                                                  @Valid @RequestBody RollbackRequest request) {
        return ApiResponse.ok(scriptService.rollback(teamId, projectId, repositoryId, scriptId,
                principal(authentication), request.versionNo()));
    }

    private static DwmPrincipal principal(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new com.dwm.common.DwmException(com.dwm.common.ErrorCode.UNAUTHORIZED, "未认证");
        }
        return principal;
    }

    public record CreateScriptRequest(
            @NotBlank String name,
            String description,
            String defaultDb,
            Integer timeoutSec,
            Boolean enabled,
            @NotBlank String content) {
    }

    public record UpdateScriptRequest(String name, String description, String defaultDb,
                                      Integer timeoutSec, Boolean enabled) {
    }

    public record VersionRequest(@NotBlank String content) {
    }

    public record RollbackRequest(int versionNo) {
    }
}
