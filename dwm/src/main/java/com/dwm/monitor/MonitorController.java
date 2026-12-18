package com.dwm.monitor;

import com.dwm.common.ApiResponse;
import com.dwm.security.RequireTeamRole;
import com.dwm.team.TeamRole;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class MonitorController {

    private final MonitorService monitorService;
    private final ProbeService probeService;

    public MonitorController(MonitorService monitorService, ProbeService probeService) {
        this.monitorService = monitorService;
        this.probeService = probeService;
    }

    @GetMapping("/teams/{teamId}/monitor/overview")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<MonitorViews.OverviewView> teamOverview(@PathVariable Long teamId) {
        return ApiResponse.ok(monitorService.overview(teamId));
    }

    /** 全局概览：服务层校验平台 ADMIN，非 ADMIN 返回 403。 */
    @GetMapping("/monitor/overview")
    public ApiResponse<MonitorViews.OverviewView> globalOverview() {
        return ApiResponse.ok(monitorService.overview(null));
    }

    @GetMapping("/teams/{teamId}/monitor/probes")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<List<MonitorViews.ProbeView>> teamProbes(@PathVariable Long teamId) {
        return ApiResponse.ok(probeService.listTeamProbes(teamId));
    }

    @GetMapping("/teams/{teamId}/monitor/probes/{connectionId}")
    @RequireTeamRole(TeamRole.VIEWER)
    public ApiResponse<MonitorViews.ProbeView> teamProbe(@PathVariable Long teamId,
                                                         @PathVariable Long connectionId) {
        return ApiResponse.ok(probeService.getTeamProbe(teamId, connectionId));
    }

    /** 全局探活列表：服务层校验平台 ADMIN。 */
    @GetMapping("/monitor/probes")
    public ApiResponse<List<MonitorViews.ProbeView>> allProbes() {
        return ApiResponse.ok(probeService.listAllProbes());
    }
}
