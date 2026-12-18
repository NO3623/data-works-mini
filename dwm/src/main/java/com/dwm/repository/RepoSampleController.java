package com.dwm.repository;

import com.dwm.common.ApiResponse;
import com.dwm.security.RequireTeamRole;
import com.dwm.team.TeamRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/samples")
public class RepoSampleController {

    private final RepoSampleService service;

    public RepoSampleController(RepoSampleService service) {
        this.service = service;
    }

    @PostMapping
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RepoSample> save(@PathVariable Long teamId,
                                        @PathVariable Long projectId,
                                        @PathVariable Long repositoryId,
                                        @Valid @RequestBody SaveSampleRequest request) {
        return ApiResponse.ok(service.save(teamId, projectId, repositoryId,
                request.connectionId(), request.dbName(), request.tableName(),
                request.sample(), request.rowCount(), request.truncated()));
    }

    @GetMapping
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<RepoSample>> list(@PathVariable Long teamId,
                                              @PathVariable Long projectId,
                                              @PathVariable Long repositoryId) {
        return ApiResponse.ok(service.list(teamId, projectId, repositoryId));
    }

    @PostMapping("/{sampleId}/refresh")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<RepoTableMetaService.RefreshResult> refresh(@PathVariable Long teamId,
                                                                   @PathVariable Long projectId,
                                                                   @PathVariable Long repositoryId,
                                                                   @PathVariable Long sampleId) {
        return ApiResponse.ok(service.refresh(teamId, projectId, repositoryId, sampleId));
    }

    public record SaveSampleRequest(
            Long connectionId,
            @NotBlank String dbName,
            @NotBlank String tableName,
            String sample,
            long rowCount,
            boolean truncated) {
    }
}
