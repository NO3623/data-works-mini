package com.dwm.ops;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ClockProvider;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OpsServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");

    @Mock private TeamAccessGuard accessGuard;
    @Mock private TeamMapper teamMapper;
    @Mock private AuditService auditService;
    @Mock private ClockProvider clockProvider;

    private OpsService service;
    private final DwmPrincipal developer = new DwmPrincipal(21L, "dev", "USER", "LOCAL");

    @BeforeEach
    void setUp() {
        service = new OpsService(accessGuard, teamMapper, auditService, clockProvider);
        Team team = new Team();
        team.setId(5L);
        team.setCode("team_a");
        team.setName("team_a");
        when(teamMapper.findById(5L)).thenReturn(team);
    }

    @Test
    void dangerousActionWithoutConfirmIsRejectedWith400AndNoAudit() {
        assertThatThrownBy(() -> service.requestAction(5L,
                new OpsRequests.OpsActionRequest("CLEAN_WAREHOUSE", null, "清理旧分区", null), developer))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> {
                    DwmException dwm = (DwmException) ex;
                    assertThat(dwm.getErrorCode()).isEqualTo(ErrorCode.OPS_CONFIRM_REQUIRED);
                    assertThat(dwm.getErrorCode().getHttpStatus()).isEqualTo(400);
                    assertThat(dwm.getMessage()).contains("confirm=true");
                });

        assertThatThrownBy(() -> service.requestAction(5L,
                new OpsRequests.OpsActionRequest("RESTART_HIVE", false, "重启", null), developer))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.OPS_CONFIRM_REQUIRED));

        verifyNoInteractions(auditService);
        verify(accessGuard, org.mockito.Mockito.times(2)).require(5L, TeamRole.DEVELOPER);
    }

    @Test
    void confirmedActionWritesWarnAuditAndReturnsManualGuidance() {
        when(clockProvider.now()).thenReturn(NOW);

        OpsViews.OpsActionView view = service.requestAction(5L,
                new OpsRequests.OpsActionRequest("clean_warehouse", true, "清理废弃分区", "warehouse/team_a"),
                developer);

        verify(accessGuard).require(5L, TeamRole.DEVELOPER);
        assertThat(view.action()).isEqualTo("CLEAN_WAREHOUSE");
        assertThat(view.auditAction()).isEqualTo(OpsService.OPS_ACTION_AUDIT);
        assertThat(view.auditRecorded()).isTrue();
        assertThat(view.executed()).isFalse();
        assertThat(view.severity()).isEqualTo("WARN");
        assertThat(view.message()).isEqualTo("已记录审计，需人工执行");
        assertThat(view.guidance()).contains("docker.sock").contains("人工");
        assertThat(view.requestedAt()).isEqualTo(NOW);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> detailCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(eq(5L), eq("OPS_ACTION_REQUESTED"), eq("ops"),
                eq("CLEAN_WAREHOUSE"), eq("WARN"), detailCaptor.capture());
        Map<String, Object> detail = detailCaptor.getValue();
        assertThat(detail)
                .containsEntry("action", "CLEAN_WAREHOUSE")
                .containsEntry("note", "清理废弃分区")
                .containsEntry("requestedAt", NOW.toString())
                .containsEntry("executed", false)
                .containsEntry("manualRequired", true)
                .containsEntry("operatorId", 21L)
                .containsEntry("operatorUsername", "dev")
                .containsEntry("target", "warehouse/team_a");
    }

    @Test
    void invalidActionOrMissingNoteIsRejectedWithBadRequest() {
        assertThatThrownBy(() -> service.requestAction(5L,
                new OpsRequests.OpsActionRequest("DROP_ALL", true, "note", null), developer))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        assertThatThrownBy(() -> service.requestAction(5L,
                new OpsRequests.OpsActionRequest("BACKUP_DATABASE", true, "   ", null), developer))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        verifyNoInteractions(auditService);
    }

    @Test
    void runbookCatalogCoversRequiredScenariosAndIsDisplayOnly() {
        OpsViews.RunbookListView view = service.runbooks(5L);
        verify(accessGuard).require(5L, TeamRole.VIEWER);
        assertThat(view.commandsDisplayOnly()).isTrue();
        List<OpsViews.RunbookView> runbooks = view.runbooks();
        assertThat(runbooks).extracting(OpsViews.RunbookView::id).containsExactlyInAnyOrder(
                "hive-container-down", "query-timeout-stuck", "derby-lock",
                "postgres-down", "disk-full", "warehouse-cleanup");
        assertThat(runbooks).allSatisfy(runbook -> {
            assertThat(runbook.autoExecuted()).isFalse();
            assertThat(runbook.steps()).isNotEmpty();
            assertThat(runbook.warnings()).isNotEmpty();
            assertThat(runbook.title()).isNotBlank();
        });
        String combined = runbooks.toString();
        assertThat(combined).contains("Hive 容器未启动").contains("查询超时").contains("Derby")
                .contains("PostgreSQL").contains("磁盘").contains("warehouse").contains("docker.sock");
        assertThat(RunbookCatalog.list()).hasSize(6);
    }
}
