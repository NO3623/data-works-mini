package com.dwm.security;

import com.dwm.team.TeamRole;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Map;

public class TeamRoleInterceptor implements HandlerInterceptor {

    private final TeamAccessGuard teamAccessGuard;

    public TeamRoleInterceptor(TeamAccessGuard teamAccessGuard) {
        this.teamAccessGuard = teamAccessGuard;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        RequireTeamRole annotation = handlerMethod.getMethodAnnotation(RequireTeamRole.class);
        if (annotation == null) {
            annotation = handlerMethod.getBeanType().getAnnotation(RequireTeamRole.class);
        }
        if (annotation == null) {
            return true;
        }
        Object raw = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        String teamIdValue = raw instanceof Map<?, ?> variables ? String.valueOf(variables.get("teamId")) : null;
        if (teamIdValue == null || teamIdValue.equals("null")) {
            return true;
        }
        teamAccessGuard.require(Long.valueOf(teamIdValue), annotation.value());
        return true;
    }
}
