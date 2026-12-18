package com.dwm.ops;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ApiResponse;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.security.RequireTeamRole;
import com.dwm.team.TeamRole;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/teams/{teamId}/ops")
public class OpsController {

    private final OpsService opsService;

    public OpsController(OpsService opsService) {
        this.opsService = opsService;
    }

    @GetMapping("/runbooks")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<OpsViews.RunbookListView> runbooks(@PathVariable Long teamId) {
        return ApiResponse.ok(opsService.runbooks(teamId));
    }

    /** 危险运维动作只留痕不执行；需 confirm=true，缺失返回 400 OPS_CONFIRM_REQUIRED。 */
    @PostMapping("/actions")
    @RequireTeamRole(TeamRole.DEVELOPER)
    public ApiResponse<OpsViews.OpsActionView> action(Authentication authentication,
                                                      @PathVariable Long teamId,
                                                      @RequestBody(required = false) OpsRequests.OpsActionRequest request) {
        return ApiResponse.ok(opsService.requestAction(teamId, request, principal(authentication)));
    }

    private static DwmPrincipal principal(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new DwmException(ErrorCode.UNAUTHORIZED, "未认证");
        }
        return principal;
    }
}
