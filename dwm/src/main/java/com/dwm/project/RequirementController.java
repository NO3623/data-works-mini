package com.dwm.project;

import com.dwm.common.ApiResponse;
import com.dwm.security.RequireTeamRole;
import com.dwm.team.TeamRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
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
@RequestMapping("/teams/{teamId}/projects/{projectId}/requirements")
public class RequirementController {

    private final RequirementService requirementService;

    public RequirementController(RequirementService requirementService) {
        this.requirementService = requirementService;
    }

    @PostMapping
    @RequireTeamRole(TeamRole.DEVELOPER)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Requirement> create(@PathVariable Long teamId,
                                           @PathVariable Long projectId,
                                           @Valid @RequestBody CreateRequirementRequest request) {
        return ApiResponse.ok(requirementService.create(teamId, projectId, request.code(),
                request.title(), request.description(), request.status(), request.ownerId()));
    }

    @GetMapping
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<Requirement>> list(@PathVariable Long teamId, @PathVariable Long projectId) {
        return ApiResponse.ok(requirementService.list(teamId, projectId));
    }

    @GetMapping("/{requirementId}")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<Requirement> get(@PathVariable Long teamId,
                                        @PathVariable Long projectId,
                                        @PathVariable Long requirementId) {
        return ApiResponse.ok(requirementService.get(teamId, projectId, requirementId));
    }

    @PatchMapping("/{requirementId}")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<Requirement> update(@PathVariable Long teamId,
                                           @PathVariable Long projectId,
                                           @PathVariable Long requirementId,
                                           @Valid @RequestBody UpdateRequirementRequest request) {
        return ApiResponse.ok(requirementService.update(teamId, projectId, requirementId,
                request.title(), request.description(), request.status()));
    }

    @DeleteMapping("/{requirementId}")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<Void> delete(@PathVariable Long teamId,
                                    @PathVariable Long projectId,
                                    @PathVariable Long requirementId) {
        requirementService.delete(teamId, projectId, requirementId);
        return ApiResponse.ok(null);
    }

    public record CreateRequirementRequest(
            @NotBlank String code,
            @NotBlank String title,
            String description,
            String status,
            Long ownerId) {
    }

    public record UpdateRequirementRequest(String title, String description, String status) {
    }
}
