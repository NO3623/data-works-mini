package com.dwm.monitor;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ClockProvider;
import com.dwm.common.DwmException;
import com.dwm.common.DwmMetrics;
import com.dwm.config.DwmProperties;
import com.dwm.dag.DagRun;
import com.dwm.dag.DagRunService;
import com.dwm.execution.ExecutionService;
import com.dwm.execution.ExecutionViews;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.TeamRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MonitorAggregationTest {

    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");

    @Mock private ExecutionService executionService;
    @Mock private DagRunService dagRunService;
    @Mock private AuditService auditService;
    @Mock private DwmMetrics metrics;
    @Mock private HeapPressureService heapPressureService;
    @Mock private TeamAccessGuard accessGuard;
    @Mock private ClockProvider clockProvider;

    private MonitorService service;

    @BeforeEach
    void setUp() {
        service = new MonitorService(executionService, dagRunService, auditService, metrics,
                heapPressureService, accessGuard, clockProvider, new DwmProperties());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void teamOverviewAggregatesTaskQueueDagHeapAndAlerts() {
        long teamId = 7L;
        when(clockProvider.now()).thenReturn(NOW);
        when(executionService.monitorStats(teamId)).thenReturn(new ExecutionViews.StatsView(
                Map.of("RUNNING", 4, "QUEUED", 2, "WAITING", 1, "SUCCESS", 5),
                Map.of("READ", 3, "WRITE", 1),
                Map.of("GLOBAL_SLOT", 2, "LOCK", 1),
                Map.of(teamId, 3),
                Map.of(teamId, 4)));
        when(dagRunService.activeRunsForMonitor()).thenReturn(List.of(
                run(10L, 7L, "RUNNING", NOW.minusSeconds(1000)),
                run(11L, 7L, "RUNNING", NOW.minusSeconds(100)),
                run(12L, 8L, "RUNNING", NOW.minusSeconds(2000))));
        when(auditService.countByTeamAndAction(teamId, MonitorService.CROSS_TEAM_DENIED_ACTION)).thenReturn(2L);
        when(metrics.retryTotal()).thenReturn(3.0);
        when(metrics.lockExpiredTotal()).thenReturn(5.0);
        when(heapPressureService.snapshots()).thenReturn(List.of(
                new HeapPressureSnapshot("h1", HeapPressureLevel.CRITICAL, 0.95, 950, 1000,
                        true, NOW, null),
                new HeapPressureSnapshot("h2", HeapPressureLevel.WARN, 0.80, 800, 1000,
                        false, NOW, null)));

        MonitorViews.OverviewView view = service.overview(teamId);

        verify(accessGuard).require(teamId, TeamRole.VIEWER);
        verify(auditService, never()).countByAction(MonitorService.CROSS_TEAM_DENIED_ACTION);
        assertThat(view.generatedAt()).isEqualTo(NOW);
        assertThat(view.teamId()).isEqualTo(teamId);
        assertThat(view.tasksByStatus()).containsEntry("RUNNING", 4).containsEntry("QUEUED", 2);
        assertThat(view.activeTotal()).isEqualTo(4);
        assertThat(view.activeByType()).containsEntry("READ", 3).containsEntry("WRITE", 1);
        assertThat(view.queueDepth()).isEqualTo(3);
        assertThat(view.queuedByTeam()).containsEntry(teamId, 3);
        assertThat(view.activeByTeam()).containsEntry(teamId, 4);
        assertThat(view.waitReasons()).containsEntry("GLOBAL_SLOT", 2).containsEntry("LOCK", 1);
        assertThat(view.retryTotal()).isEqualTo(3);
        assertThat(view.lockExpiredTotal()).isEqualTo(5);
        assertThat(view.dagStuckSeconds()).isEqualTo(1000);
        assertThat(view.dagStuckRuns()).hasSize(1);
        assertThat(view.dagStuckRuns().get(0).runId()).isEqualTo(10L);
        assertThat(view.dagStuckRuns().get(0).ageSeconds()).isEqualTo(1000);
        assertThat(view.crossTeamAccessDenied()).isEqualTo(2);
        assertThat(view.heapPressure()).hasSize(2);
        assertThat(view.heapPressure().get(0).level()).isEqualTo("CRITICAL");
        assertThat(view.heapPressure().get(0).blocksReadDispatch()).isTrue();

        // 团队活跃 4 > 3 告警；堆 CRITICAL/WARN；DAG 卡住告警
        assertThat(view.alerts()).extracting(MonitorViews.AlertView::type)
                .containsExactlyInAnyOrder("TEAM_ACTIVE_HIGH", "HEAP_PRESSURE", "HEAP_PRESSURE", "DAG_STUCK");
        MonitorViews.AlertView teamAlert = view.alerts().stream()
                .filter(alert -> "TEAM_ACTIVE_HIGH".equals(alert.type())).findFirst().orElseThrow();
        assertThat(teamAlert.severity()).isEqualTo("WARN");
        assertThat(teamAlert.detail()).containsEntry("teamId", teamId)
                .containsEntry("active", 4).containsEntry("threshold", 3);
        assertThat(view.alerts()).filteredOn(alert -> "HEAP_PRESSURE".equals(alert.type()))
                .extracting(MonitorViews.AlertView::severity)
                .containsExactlyInAnyOrder("CRITICAL", "WARN");
    }

    @Test
    void teamActiveThresholdIsStrictlyGreaterThanThree() {
        long teamId = 7L;
        when(clockProvider.now()).thenReturn(NOW);
        when(executionService.monitorStats(teamId)).thenReturn(new ExecutionViews.StatsView(
                Map.of("RUNNING", 3),
                Map.of("READ", 2, "WRITE", 1),
                Map.of(),
                Map.of(),
                Map.of(teamId, 3)));
        when(dagRunService.activeRunsForMonitor()).thenReturn(List.of());
        when(auditService.countByTeamAndAction(teamId, MonitorService.CROSS_TEAM_DENIED_ACTION)).thenReturn(0L);
        when(metrics.retryTotal()).thenReturn(0.0);
        when(metrics.lockExpiredTotal()).thenReturn(0.0);
        when(heapPressureService.snapshots()).thenReturn(List.of());

        MonitorViews.OverviewView view = service.overview(teamId);
        assertThat(view.activeByTeam()).containsEntry(teamId, 3);
        assertThat(view.alerts()).isEmpty();
        assertThat(view.dagStuckSeconds()).isZero();
        assertThat(view.heapPressure()).isEmpty();
    }

    @Test
    void globalOverviewRequiresAdminAndUsesGlobalCounters() {
        when(clockProvider.now()).thenReturn(NOW);
        Map<Long, Integer> runningByTeam = new LinkedHashMap<>();
        runningByTeam.put(7L, 3);
        runningByTeam.put(8L, 4);
        when(executionService.monitorStats(null)).thenReturn(new ExecutionViews.StatsView(
                Map.of("RUNNING", 7, "QUEUED", 2, "WAITING", 1),
                Map.of("READ", 5, "WRITE", 2),
                Map.of("GLOBAL_SLOT", 2, "LOCK", 1),
                Map.of(7L, 2),
                runningByTeam));
        when(dagRunService.activeRunsForMonitor()).thenReturn(List.of(
                run(10L, 7L, "RUNNING", NOW.minusSeconds(1000)),
                run(12L, 8L, "RUNNING", NOW.minusSeconds(2000))));
        when(auditService.countByAction(MonitorService.CROSS_TEAM_DENIED_ACTION)).thenReturn(9L);
        when(metrics.retryTotal()).thenReturn(7.0);
        when(metrics.lockExpiredTotal()).thenReturn(1.0);
        when(heapPressureService.snapshots()).thenReturn(List.of());

        // 普通用户访问全局概览：403 FORBIDDEN
        authenticate(new DwmPrincipal(99L, "user", "USER", "LOCAL"));
        assertThatThrownBy(() -> service.overview(null))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode().getHttpStatus()).isEqualTo(403));
        verifyNoInteractions(accessGuard);

        // ADMIN 可读全局
        authenticate(new DwmPrincipal(1L, "admin", "ADMIN", "LOCAL"));
        MonitorViews.OverviewView view = service.overview(null);
        assertThat(view.teamId()).isNull();
        assertThat(view.activeTotal()).isEqualTo(7);
        assertThat(view.activeByType()).containsEntry("READ", 5).containsEntry("WRITE", 2);
        assertThat(view.queueDepth()).isEqualTo(3);
        assertThat(view.queuedByTeam()).containsEntry(7L, 2);
        assertThat(view.activeByTeam()).containsEntry(7L, 3).containsEntry(8L, 4);
        assertThat(view.crossTeamAccessDenied()).isEqualTo(9);
        assertThat(view.retryTotal()).isEqualTo(7);
        assertThat(view.lockExpiredTotal()).isEqualTo(1);
        assertThat(view.dagStuckSeconds()).isEqualTo(2000);
        assertThat(view.dagStuckRuns()).hasSize(2);
        // 仅 team 8 活跃 4 > 3 触发阈值告警
        assertThat(view.alerts()).filteredOn(alert -> "TEAM_ACTIVE_HIGH".equals(alert.type()))
                .hasSize(1)
                .first()
                .satisfies(alert -> assertThat(alert.detail()).containsEntry("teamId", 8L)
                        .containsEntry("active", 4));
    }

    private static DagRun run(Long id, Long teamId, String status, Instant startedAt) {
        DagRun run = new DagRun();
        run.setId(id);
        run.setDagId(id + 100);
        run.setTeamId(teamId);
        run.setStatus(status);
        run.setStartedAt(startedAt);
        return run;
    }

    private static void authenticate(DwmPrincipal principal) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, "", principal.getAuthorities()));
    }
}
