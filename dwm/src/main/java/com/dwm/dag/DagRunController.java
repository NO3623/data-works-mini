package com.dwm.dag;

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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class DagRunController {

    private final DagRunService runService;

    public DagRunController(DagRunService runService) {
        this.runService = runService;
    }

    @PostMapping("/teams/{teamId}/dags/{dagId}/runs")
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DagViews.RunView> trigger(Authentication authentication,
                                                 @PathVariable Long teamId,
                                                 @PathVariable Long dagId,
                                                 @RequestBody(required = false) DagRequests.TriggerRunRequest request) {
        Map<String, Object> params = request == null || request.params() == null ? Map.of() : request.params();
        return ApiResponse.ok(runService.trigger(teamId, dagId, principal(authentication), params));
    }

    @PostMapping("/teams/{teamId}/dag-runs")
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DagViews.RunView> triggerFromBody(Authentication authentication,
                                                         @PathVariable Long teamId,
                                                         @RequestBody DagRequests.TriggerRunRequest request) {
        if (request == null || request.dagId() == null) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "dagId 必填");
        }
        Map<String, Object> params = request.params() == null ? Map.of() : request.params();
        return ApiResponse.ok(runService.trigger(teamId, request.dagId(), principal(authentication), params));
    }

    @GetMapping({"/teams/{teamId}/dag-runs", "/dag-runs"})
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<DagViews.RunView>> list(
            @PathVariable(name = "teamId", required = false) Long pathTeamId,
            @RequestParam(name = "teamId", required = false) Long queryTeamId,
            @RequestParam(name = "dagId", required = false) Long dagId,
            @RequestParam(name = "repositoryId", required = false) Long repositoryId,
            @RequestParam(name = "status", required = false) String status) {
        Long teamId = pathTeamId != null ? pathTeamId : queryTeamId;
        if (teamId == null) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "teamId 必填");
        }
        return ApiResponse.ok(runService.list(teamId, dagId, repositoryId, status));
    }

    @GetMapping({"/teams/{teamId}/dag-runs/{runId}", "/dag-runs/{runId}"})
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<DagViews.RunDetailView> get(
            @PathVariable(name = "teamId", required = false) Long pathTeamId,
            @PathVariable Long runId) {
        return ApiResponse.ok(runService.get(effectiveTeamId(pathTeamId, runId), runId));
    }

    @GetMapping({"/teams/{teamId}/dag-runs/{runId}/graph", "/dag-runs/{runId}/graph"})
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<DagViews.GraphView> graph(
            @PathVariable(name = "teamId", required = false) Long pathTeamId,
            @PathVariable Long runId) {
        return ApiResponse.ok(runService.graph(effectiveTeamId(pathTeamId, runId), runId));
    }

    @GetMapping({"/teams/{teamId}/dag-runs/{runId}/timeline", "/dag-runs/{runId}/timeline"})
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<DagViews.TimelineView> timeline(
            @PathVariable(name = "teamId", required = false) Long pathTeamId,
            @PathVariable Long runId) {
        return ApiResponse.ok(runService.timeline(effectiveTeamId(pathTeamId, runId), runId));
    }

    @PostMapping({"/teams/{teamId}/dag-runs/{runId}/rerun", "/dag-runs/{runId}/rerun"})
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DagViews.RunView> rerun(Authentication authentication,
                                               @PathVariable(name = "teamId", required = false) Long pathTeamId,
                                               @PathVariable Long runId,
                                               @RequestBody(required = false) DagRequests.RerunRequest request) {
        return ApiResponse.ok(runService.rerun(effectiveTeamId(pathTeamId, runId), runId,
                principal(authentication), request == null ? new DagRequests.RerunRequest(null, null) : request));
    }

    @PostMapping({"/teams/{teamId}/dag-runs/{runId}/cancel", "/dag-runs/{runId}/cancel"})
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<DagViews.RunView> cancel(Authentication authentication,
                                                @PathVariable(name = "teamId", required = false) Long pathTeamId,
                                                @PathVariable Long runId) {
        return ApiResponse.ok(runService.cancelRun(effectiveTeamId(pathTeamId, runId), runId,
                principal(authentication)));
    }

    @PostMapping({"/teams/{teamId}/dag-runs/{runId}/nodes/{nodeId}/retry",
            "/dag-runs/{runId}/nodes/{nodeId}/retry"})
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<DagViews.RunView> retryNode(Authentication authentication,
                                                   @PathVariable(name = "teamId", required = false) Long pathTeamId,
                                                   @PathVariable Long runId,
                                                   @PathVariable Long nodeId) {
        return ApiResponse.ok(runService.retryNode(effectiveTeamId(pathTeamId, runId), runId, nodeId,
                principal(authentication)));
    }

    @PostMapping({"/teams/{teamId}/dag-runs/{runId}/nodes/{nodeId}/skip",
            "/dag-runs/{runId}/nodes/{nodeId}/skip"})
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<DagViews.RunView> skipNode(Authentication authentication,
                                                  @PathVariable(name = "teamId", required = false) Long pathTeamId,
                                                  @PathVariable Long runId,
                                                  @PathVariable Long nodeId) {
        return ApiResponse.ok(runService.skipNode(effectiveTeamId(pathTeamId, runId), runId, nodeId,
                principal(authentication)));
    }

    @PostMapping({"/teams/{teamId}/dag-runs/{runId}/nodes/{nodeId}/cancel",
            "/dag-runs/{runId}/nodes/{nodeId}/cancel"})
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<DagViews.RunView> cancelNode(Authentication authentication,
                                                    @PathVariable(name = "teamId", required = false) Long pathTeamId,
                                                    @PathVariable Long runId,
                                                    @PathVariable Long nodeId) {
        return ApiResponse.ok(runService.cancelNode(effectiveTeamId(pathTeamId, runId), runId, nodeId,
                principal(authentication)));
    }

    private Long effectiveTeamId(Long pathTeamId, Long runId) {
        if (pathTeamId != null) {
            return pathTeamId;
        }
        return runService.resolveTeamIdByRun(runId);
    }

    private static DwmPrincipal principal(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new DwmException(ErrorCode.UNAUTHORIZED, "未认证");
        }
        return principal;
    }
}
