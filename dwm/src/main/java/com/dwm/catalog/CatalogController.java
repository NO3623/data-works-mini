package com.dwm.catalog;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ApiResponse;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.security.RequireTeamRole;
import com.dwm.team.TeamRole;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/teams/{teamId}/connections/{connectionId}/catalog")
public class CatalogController {

    private final MetadataQueryService metadataQueryService;
    private final SampleQueryService sampleQueryService;

    public CatalogController(MetadataQueryService metadataQueryService,
                             SampleQueryService sampleQueryService) {
        this.metadataQueryService = metadataQueryService;
        this.sampleQueryService = sampleQueryService;
    }

    @GetMapping("/databases")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<String>> databases(@PathVariable Long teamId, @PathVariable Long connectionId) {
        return ApiResponse.ok(metadataQueryService.listDatabases(teamId, connectionId));
    }

    @GetMapping("/databases/{database}/tables")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<String>> tables(@PathVariable Long teamId,
                                            @PathVariable Long connectionId,
                                            @PathVariable String database) {
        return ApiResponse.ok(metadataQueryService.listTables(teamId, connectionId, database));
    }

    @GetMapping("/databases/{database}/tables/{table}/columns")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<CatalogViews.ColumnInfo>> columns(@PathVariable Long teamId,
                                                              @PathVariable Long connectionId,
                                                              @PathVariable String database,
                                                              @PathVariable String table) {
        return ApiResponse.ok(metadataQueryService.listColumns(teamId, connectionId, database, table));
    }

    @GetMapping("/databases/{database}/tables/{table}/partitions")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<String>> partitions(@PathVariable Long teamId,
                                                @PathVariable Long connectionId,
                                                @PathVariable String database,
                                                @PathVariable String table) {
        return ApiResponse.ok(metadataQueryService.listPartitions(teamId, connectionId, database, table));
    }

    @GetMapping("/databases/{database}/tables/{table}/ddl")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<CatalogViews.DdlView> ddl(@PathVariable Long teamId,
                                                 @PathVariable Long connectionId,
                                                 @PathVariable String database,
                                                 @PathVariable String table) {
        return ApiResponse.ok(metadataQueryService.showCreateTable(teamId, connectionId, database, table));
    }

    /** 采样提交需要 DEVELOPER（与手动执行提交一致）；实际执行复用共享队列。 */
    @PostMapping("/databases/{database}/tables/{table}/sample")
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CatalogViews.SampleView> sample(
            Authentication authentication,
            @PathVariable Long teamId,
            @PathVariable Long connectionId,
            @PathVariable String database,
            @PathVariable String table,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestBody(required = false) CatalogRequests.SampleRequest request) {
        Integer effectiveLimit = request != null && request.limit() != null ? request.limit() : limit;
        return ApiResponse.ok(sampleQueryService.sample(teamId, connectionId, database, table,
                effectiveLimit, principal(authentication)));
    }

    private static DwmPrincipal principal(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new DwmException(ErrorCode.UNAUTHORIZED, "未认证");
        }
        return principal;
    }
}
