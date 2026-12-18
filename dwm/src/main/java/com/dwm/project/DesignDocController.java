package com.dwm.project;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ApiResponse;
import com.dwm.security.RequireTeamRole;
import com.dwm.team.TeamRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/teams/{teamId}/projects/{projectId}/design-docs")
public class DesignDocController {

    private final DesignDocService designDocService;

    public DesignDocController(DesignDocService designDocService) {
        this.designDocService = designDocService;
    }

    @PostMapping
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DesignDoc> create(@PathVariable Long teamId,
                                         @PathVariable Long projectId,
                                         Authentication authentication,
                                         @Valid @RequestBody CreateDesignDocRequest request) {
        return ApiResponse.ok(designDocService.create(teamId, projectId, ProjectController.principal(authentication),
                request.requirementId(), request.title(), request.docType(), request.status(), request.content()));
    }

    @GetMapping
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<DesignDoc>> list(@PathVariable Long teamId, @PathVariable Long projectId) {
        return ApiResponse.ok(designDocService.list(teamId, projectId));
    }

    @GetMapping("/{docId}")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<DesignDoc> get(@PathVariable Long teamId,
                                      @PathVariable Long projectId,
                                      @PathVariable Long docId) {
        return ApiResponse.ok(designDocService.get(teamId, projectId, docId));
    }

    @PostMapping("/{docId}/versions")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<DesignDocVersion> saveVersion(@PathVariable Long teamId,
                                                     @PathVariable Long projectId,
                                                     @PathVariable Long docId,
                                                     Authentication authentication,
                                                     @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(designDocService.saveVersion(teamId, projectId, docId,
                ProjectController.principal(authentication), request.content()));
    }

    @GetMapping("/{docId}/versions/{versionNo}")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<DesignDocVersion> getVersion(@PathVariable Long teamId,
                                                    @PathVariable Long projectId,
                                                    @PathVariable Long docId,
                                                    @PathVariable int versionNo) {
        return ApiResponse.ok(designDocService.getVersion(teamId, projectId, docId, versionNo));
    }

    @PostMapping("/{docId}/rollback")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<DesignDocVersion> rollback(@PathVariable Long teamId,
                                                  @PathVariable Long projectId,
                                                  @PathVariable Long docId,
                                                  Authentication authentication,
                                                  @Valid @RequestBody RollbackRequest request) {
        return ApiResponse.ok(designDocService.rollback(teamId, projectId, docId,
                ProjectController.principal(authentication), request.versionNo()));
    }

    public record CreateDesignDocRequest(
            Long requirementId,
            @NotBlank String title,
            String docType,
            String status,
            @NotBlank String content) {
    }

    public record VersionRequest(@NotBlank String content) {
    }

    public record RollbackRequest(int versionNo) {
    }
}
