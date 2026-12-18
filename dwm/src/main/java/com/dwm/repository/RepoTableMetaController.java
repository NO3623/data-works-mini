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
@RequestMapping("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/table-meta")
public class RepoTableMetaController {

    private final RepoTableMetaService service;

    public RepoTableMetaController(RepoTableMetaService service) {
        this.service = service;
    }

    @PostMapping
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RepoTableMeta> save(@PathVariable Long teamId,
                                           @PathVariable Long projectId,
                                           @PathVariable Long repositoryId,
                                           @Valid @RequestBody SaveMetaRequest request) {
        return ApiResponse.ok(service.save(teamId, projectId, repositoryId,
                request.connectionId(), request.dbName(), request.tableName(),
                request.columns(), request.ddl(), request.partitions()));
    }

    @GetMapping
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<RepoTableMeta>> list(@PathVariable Long teamId,
                                                 @PathVariable Long projectId,
                                                 @PathVariable Long repositoryId) {
        return ApiResponse.ok(service.list(teamId, projectId, repositoryId));
    }

    @PostMapping("/{metaId}/refresh")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<RepoTableMetaService.RefreshResult> refresh(@PathVariable Long teamId,
                                                                   @PathVariable Long projectId,
                                                                   @PathVariable Long repositoryId,
                                                                   @PathVariable Long metaId) {
        return ApiResponse.ok(service.refresh(teamId, projectId, repositoryId, metaId));
    }

    public record SaveMetaRequest(
            Long connectionId,
            @NotBlank String dbName,
            @NotBlank String tableName,
            String columns,
            String ddl,
            String partitions) {
    }
}
