package com.dwm.execution;

import com.dwm.common.ApiResponse;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.security.RequireTeamRole;
import com.dwm.team.TeamRole;
import jakarta.validation.Valid;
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

@RestController
public class ExecutionController {

    private final ExecutionService executionService;

    public ExecutionController(ExecutionService executionService) {
        this.executionService = executionService;
    }

    @PostMapping({
            "/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/executions",
            "/teams/{teamId}/repositories/{repositoryId}/executions"
    })
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ExecutionViews.TaskView> submit(
            Authentication authentication,
            @PathVariable Long teamId,
            @PathVariable(name = "projectId", required = false) Long projectId,
            @PathVariable Long repositoryId,
            @Valid @RequestBody ExecutionRequests.SubmitExecutionRequest request) {
        if (projectId != null) {
            return ApiResponse.ok(executionService.submit(authentication, teamId, projectId, repositoryId, request));
        }
        return ApiResponse.ok(executionService.submit(authentication, teamId, repositoryId, request));
    }

    @PostMapping("/repositories/{repositoryId}/executions")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ExecutionViews.TaskView> submitWithoutTeamPath(
            Authentication authentication,
            @PathVariable Long repositoryId,
            @Valid @RequestBody ExecutionRequests.SubmitExecutionRequest request) {
        return ApiResponse.ok(executionService.submit(authentication, repositoryId, request));
    }

    @GetMapping({"/teams/{teamId}/executions", "/executions"})
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<ExecutionViews.TaskView>> list(
            @PathVariable(name = "teamId", required = false) Long pathTeamId,
            @RequestParam(name = "teamId", required = false) Long queryTeamId,
            @RequestParam(name = "status", required = false) String status) {
        Long teamId = pathTeamId != null ? pathTeamId : queryTeamId;
        if (teamId == null) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "teamId 必填");
        }
        return ApiResponse.ok(executionService.list(teamId, status));
    }

    @GetMapping({"/teams/{teamId}/executions/{taskId}", "/executions/{taskId}"})
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<ExecutionViews.TaskView> get(
            @PathVariable(name = "teamId", required = false) Long pathTeamId,
            @PathVariable Long taskId) {
        return ApiResponse.ok(executionService.get(effectiveTeamId(pathTeamId, taskId), taskId));
    }

    @GetMapping({"/teams/{teamId}/executions/{taskId}/result", "/executions/{taskId}/result"})
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<ExecutionViews.ResultView> result(
            @PathVariable(name = "teamId", required = false) Long pathTeamId,
            @PathVariable Long taskId) {
        return ApiResponse.ok(executionService.result(effectiveTeamId(pathTeamId, taskId), taskId));
    }

    @PostMapping({"/teams/{teamId}/executions/{taskId}/cancel", "/executions/{taskId}/cancel"})
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<ExecutionViews.TaskView> cancel(
            @PathVariable(name = "teamId", required = false) Long pathTeamId,
            @PathVariable Long taskId) {
        return ApiResponse.ok(executionService.cancel(effectiveTeamId(pathTeamId, taskId), taskId));
    }

    @GetMapping("/monitor/queue")
    public ApiResponse<ExecutionViews.QueueView> queue() {
        return ApiResponse.ok(executionService.queue());
    }

    @GetMapping("/teams/{teamId}/monitor/queue")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<ExecutionViews.QueueView> teamQueue(@PathVariable Long teamId) {
        return ApiResponse.ok(executionService.queue(teamId));
    }

    private Long effectiveTeamId(Long pathTeamId, Long taskId) {
        if (pathTeamId != null) {
            return pathTeamId;
        }
        ExecutionTask task = executionService.findTask(taskId);
        if (task == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "执行任务不存在");
        }
        return task.getTeamId();
    }
}
