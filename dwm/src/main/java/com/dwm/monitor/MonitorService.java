package com.dwm.monitor;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ClockProvider;
import com.dwm.common.DwmException;
import com.dwm.common.DwmMetrics;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import com.dwm.dag.DagRun;
import com.dwm.dag.DagRunService;
import com.dwm.execution.ExecutionService;
import com.dwm.execution.ExecutionViews;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.TeamRole;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** M8 监控聚合：任务/队列统计、HEAP 压力与告警；只读依赖 execution/dag/security。 */
@Service
public class MonitorService {

    public static final String CROSS_TEAM_DENIED_ACTION = "CROSS_TEAM_ACCESS_DENIED";

    private final ExecutionService executionService;
    private final DagRunService dagRunService;
    private final AuditService auditService;
    private final DwmMetrics metrics;
    private final HeapPressureService heapPressureService;
    private final TeamAccessGuard accessGuard;
    private final ClockProvider clockProvider;
    private final DwmProperties properties;

    public MonitorService(ExecutionService executionService,
                          DagRunService dagRunService,
                          AuditService auditService,
                          DwmMetrics metrics,
                          HeapPressureService heapPressureService,
                          TeamAccessGuard accessGuard,
                          ClockProvider clockProvider,
                          DwmProperties properties) {
        this.executionService = executionService;
        this.dagRunService = dagRunService;
        this.auditService = auditService;
        this.metrics = metrics;
        this.heapPressureService = heapPressureService;
        this.accessGuard = accessGuard;
        this.clockProvider = clockProvider;
        this.properties = properties;
    }

    /** teamId 非空：团队概览（VIEWER）；teamId 为空：全局概览（仅平台 ADMIN）。 */
    public MonitorViews.OverviewView overview(Long teamId) {
        if (teamId != null) {
            accessGuard.require(teamId, TeamRole.VIEWER);
        } else {
            requireAdmin();
        }
        Instant now = clockProvider.now();
        ExecutionViews.StatsView stats = executionService.monitorStats(teamId);

        Map<String, Integer> activeByType = new LinkedHashMap<>();
        activeByType.put("READ", stats.runningByType().getOrDefault("READ", 0));
        activeByType.put("WRITE", stats.runningByType().getOrDefault("WRITE", 0));

        int activeTotal = stats.byStatus().getOrDefault("RUNNING", 0);
        int queueDepth = stats.byStatus().getOrDefault("QUEUED", 0)
                + stats.byStatus().getOrDefault("WAITING", 0);

        long stuckThreshold = properties.getMonitor().getDagStuckSec();
        List<DagRun> activeRuns = dagRunService.activeRunsForMonitor();
        List<MonitorViews.StuckRunView> stuckRuns =
                DagStuckCalculator.stuckRuns(activeRuns, now, stuckThreshold, teamId);
        long dagStuckSeconds = stuckRuns.isEmpty() ? 0L : stuckRuns.get(0).ageSeconds();

        long crossTeamDenied = teamId == null
                ? auditService.countByAction(CROSS_TEAM_DENIED_ACTION)
                : auditService.countByTeamAndAction(teamId, CROSS_TEAM_DENIED_ACTION);

        List<MonitorViews.HeapPressureView> heapPressure = new ArrayList<>();
        for (HeapPressureSnapshot snapshot : heapPressureService.snapshots()) {
            heapPressure.add(new MonitorViews.HeapPressureView(
                    snapshot.host(), snapshot.level().name(), snapshot.ratio(),
                    snapshot.heapUsed(), snapshot.heapMax(), snapshot.blocksReadDispatch(),
                    snapshot.updatedAt(), snapshot.reason()));
        }

        List<MonitorViews.AlertView> alerts = new ArrayList<>();
        int teamThreshold = properties.getMonitor().getTeamActiveWarnThreshold();
        for (Map.Entry<Long, Integer> entry : stats.runningByTeam().entrySet()) {
            if (entry.getValue() != null && entry.getValue() > teamThreshold) {
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("teamId", entry.getKey());
                detail.put("active", entry.getValue());
                detail.put("threshold", teamThreshold);
                alerts.add(new MonitorViews.AlertView("TEAM_ACTIVE_HIGH", "WARN",
                        "团队活跃任务数超过阈值 " + teamThreshold, detail));
            }
        }
        for (MonitorViews.HeapPressureView heap : heapPressure) {
            if ("CRITICAL".equals(heap.level())) {
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("host", heap.host());
                detail.put("ratio", heap.ratio());
                detail.put("blocksReadDispatch", true);
                alerts.add(new MonitorViews.AlertView("HEAP_PRESSURE", "CRITICAL",
                        "HS2 堆压力超过 0.90，已停止派发只读任务", detail));
            } else if ("WARN".equals(heap.level())) {
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("host", heap.host());
                detail.put("ratio", heap.ratio());
                alerts.add(new MonitorViews.AlertView("HEAP_PRESSURE", "WARN",
                        "HS2 堆压力超过 0.75 且持续 5 分钟", detail));
            }
        }
        if (!stuckRuns.isEmpty()) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("count", stuckRuns.size());
            detail.put("thresholdSeconds", stuckThreshold);
            alerts.add(new MonitorViews.AlertView("DAG_STUCK", "WARN",
                    "存在超过 " + stuckThreshold + " 秒未推进的 DAG 运行", detail));
        }

        return new MonitorViews.OverviewView(
                now,
                teamId,
                stats.byStatus(),
                activeTotal,
                activeByType,
                queueDepth,
                stats.queuedByTeam(),
                stats.runningByTeam(),
                stats.waitReasons(),
                Math.round(metrics.retryTotal()),
                Math.round(metrics.lockExpiredTotal()),
                dagStuckSeconds,
                stuckRuns,
                crossTeamDenied,
                alerts,
                heapPressure);
    }

    private void requireAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new DwmException(ErrorCode.UNAUTHORIZED, ErrorCode.UNAUTHORIZED.getDefaultMessage());
        }
        if (!"ADMIN".equalsIgnoreCase(principal.getGlobalRole())) {
            throw new DwmException(ErrorCode.FORBIDDEN, "全局监控概览仅平台 ADMIN 可访问");
        }
    }
}
