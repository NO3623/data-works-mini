package com.dwm.team;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ApiResponse;
import com.dwm.security.RequireTeamRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/teams")
public class TeamController {

    private final TeamService teamService;

    public TeamController(TeamService teamService) {
        this.teamService = teamService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Team> create(Authentication authentication,
                                    @Valid @RequestBody CreateTeamRequest request) {
        return ApiResponse.ok(teamService.createTeam(principal(authentication),
                request.code(), request.name(), request.description()));
    }

    @GetMapping
    public ApiResponse<List<Team>> list(Authentication authentication) {
        return ApiResponse.ok(teamService.listTeams(principal(authentication)));
    }

    @GetMapping("/{teamId}")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<Team> get(Authentication authentication, @PathVariable Long teamId) {
        return ApiResponse.ok(teamService.getTeam(principal(authentication), teamId));
    }

    @PutMapping("/{teamId}")
    @RequireTeamRole(TeamRole.ADMIN)
    public ApiResponse<Team> update(Authentication authentication,
                                    @PathVariable Long teamId,
                                    @Valid @RequestBody UpdateTeamRequest request) {
        return ApiResponse.ok(teamService.updateTeam(principal(authentication),
                teamId, request.name(), request.description()));
    }

    @PatchMapping("/{teamId}/pause")
    @RequireTeamRole(TeamRole.ADMIN)
    public ApiResponse<Team> setPaused(@PathVariable Long teamId,
                                       @Valid @RequestBody PauseTeamRequest request) {
        return ApiResponse.ok(teamService.setPaused(teamId, request.paused()));
    }

    @DeleteMapping("/{teamId}")
    @RequireTeamRole(TeamRole.ADMIN)
    public ApiResponse<Void> delete(Authentication authentication, @PathVariable Long teamId) {
        teamService.deleteTeam(principal(authentication), teamId);
        return ApiResponse.ok(null);
    }

    @GetMapping("/{teamId}/members")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<TeamMember>> listMembers(Authentication authentication,
                                                     @PathVariable Long teamId) {
        return ApiResponse.ok(teamService.listMembers(principal(authentication), teamId));
    }

    @PostMapping("/{teamId}/members")
    @RequireTeamRole(TeamRole.ADMIN)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TeamMember> addMember(Authentication authentication,
                                             @PathVariable Long teamId,
                                             @Valid @RequestBody AddMemberRequest request) {
        return ApiResponse.ok(teamService.addMember(principal(authentication),
                teamId, request.nickname(), TeamRole.from(request.teamRole())));
    }

    @DeleteMapping("/{teamId}/members/{userId}")
    @RequireTeamRole(TeamRole.ADMIN)
    public ApiResponse<Void> removeMember(Authentication authentication,
                                          @PathVariable Long teamId,
                                          @PathVariable Long userId) {
        teamService.removeMember(principal(authentication), teamId, userId);
        return ApiResponse.ok(null);
    }

    @PatchMapping("/{teamId}/members/{userId}/role")
    @RequireTeamRole(TeamRole.ADMIN)
    public ApiResponse<Void> changeMemberRole(Authentication authentication,
                                              @PathVariable Long teamId,
                                              @PathVariable Long userId,
                                              @Valid @RequestBody MemberRoleRequest request) {
        teamService.changeMemberRole(principal(authentication), teamId, userId,
                TeamRole.from(request.teamRole()));
        return ApiResponse.ok(null);
    }

    private DwmPrincipal principal(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new com.dwm.common.DwmException(com.dwm.common.ErrorCode.UNAUTHORIZED, "未认证");
        }
        return principal;
    }

    public record CreateTeamRequest(
            @NotBlank @Pattern(regexp = "^[a-z][a-z0-9_]{1,20}$") String code,
            @NotBlank String name,
            String description) {
    }

    public record UpdateTeamRequest(@NotBlank String name, String description) {
    }

    public record AddMemberRequest(
            @NotBlank(message = "请输入用户昵称") String nickname,
            @NotBlank String teamRole) {
    }

    public record MemberRoleRequest(@NotBlank String teamRole) {
    }

    public record PauseTeamRequest(boolean paused) {
    }
}
