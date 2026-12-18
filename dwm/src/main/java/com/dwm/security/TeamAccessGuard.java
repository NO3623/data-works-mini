package com.dwm.security;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.team.TeamRole;
import com.dwm.team.TeamRoleResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class TeamAccessGuard {

    private final TeamRoleResolver roleResolver;
    private final AuditService auditService;

    public TeamAccessGuard(TeamRoleResolver roleResolver) {
        this(roleResolver, null);
    }

    @Autowired
    public TeamAccessGuard(TeamRoleResolver roleResolver, AuditService auditService) {
        this.roleResolver = roleResolver;
        this.auditService = auditService;
    }

    public void require(Long teamId, TeamRole requiredRole) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new DwmException(ErrorCode.UNAUTHORIZED, ErrorCode.UNAUTHORIZED.getDefaultMessage());
        }
        if ("ADMIN".equalsIgnoreCase(principal.getGlobalRole())) {
            return;
        }
        TeamRole actualRole = roleResolver.resolve(principal.getUserId(), teamId);
        if (actualRole == null) {
            if (auditService != null) {
                auditService.record(teamId, "TEAM_ACCESS_DENIED", "team", String.valueOf(teamId),
                        "WARN", Map.of("errorCode", ErrorCode.TEAM_RESOURCE_NOT_FOUND.name()));
            }
            // No resource fields are included: non-members must not learn whether the resource exists.
            throw new DwmException(ErrorCode.TEAM_RESOURCE_NOT_FOUND,
                    ErrorCode.TEAM_RESOURCE_NOT_FOUND.getDefaultMessage());
        }
        if (actualRole.rank() < requiredRole.rank()) {
            throw new DwmException(ErrorCode.TEAM_ROLE_INSUFFICIENT,
                    ErrorCode.TEAM_ROLE_INSUFFICIENT.getDefaultMessage());
        }
    }
}
