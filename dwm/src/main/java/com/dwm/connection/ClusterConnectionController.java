package com.dwm.connection;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ApiResponse;
import com.dwm.security.RequireTeamRole;
import com.dwm.team.TeamRole;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/teams/{teamId}/connections")
public class ClusterConnectionController {

    private final ClusterConnectionService connectionService;

    public ClusterConnectionController(ClusterConnectionService connectionService) {
        this.connectionService = connectionService;
    }

    @GetMapping
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<ConnectionResponse>> list(Authentication authentication,
                                                      @PathVariable Long teamId) {
        return ApiResponse.ok(connectionService.list(principal(authentication), teamId));
    }

    @PostMapping
    @RequireTeamRole(TeamRole.ADMIN)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ConnectionResponse> create(
            Authentication authentication,
            @PathVariable Long teamId,
            @Valid @RequestBody ConnectionRequests.CreateConnectionRequest request) {
        return ApiResponse.ok(connectionService.create(principal(authentication), teamId, request));
    }

    @GetMapping("/{connectionId}")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<ConnectionResponse> get(Authentication authentication,
                                               @PathVariable Long teamId,
                                               @PathVariable Long connectionId) {
        return ApiResponse.ok(connectionService.get(principal(authentication), teamId, connectionId));
    }

    @PutMapping("/{connectionId}")
    @RequireTeamRole(TeamRole.ADMIN)
    public ApiResponse<ConnectionResponse> update(
            Authentication authentication,
            @PathVariable Long teamId,
            @PathVariable Long connectionId,
            @Valid @RequestBody ConnectionRequests.UpdateConnectionRequest request) {
        return ApiResponse.ok(connectionService.update(principal(authentication), teamId, connectionId, request));
    }

    @DeleteMapping("/{connectionId}")
    @RequireTeamRole(TeamRole.ADMIN)
    public ApiResponse<Void> delete(Authentication authentication,
                                    @PathVariable Long teamId,
                                    @PathVariable Long connectionId) {
        connectionService.delete(principal(authentication), teamId, connectionId);
        return ApiResponse.ok(null);
    }

    @PostMapping("/{connectionId}/test")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<Boolean> test(Authentication authentication,
                                     @PathVariable Long teamId,
                                     @PathVariable Long connectionId) {
        return ApiResponse.ok(connectionService.test(principal(authentication), teamId, connectionId));
    }

    private static DwmPrincipal principal(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new com.dwm.common.DwmException(com.dwm.common.ErrorCode.UNAUTHORIZED, "未认证");
        }
        return principal;
    }
}
