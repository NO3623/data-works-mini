package com.dwm.monitor;

import com.dwm.common.ClockProvider;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.common.SensitiveTextSanitizer;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.connection.ConnectionCryptoService;
import com.dwm.connection.HiveConnectionTester;
import com.dwm.connection.HiveProbeResult;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.TeamRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProbeServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");

    @Mock private ClusterConnectionMapper connectionMapper;
    @Mock private ConnectionCryptoService cryptoService;
    @Mock private HiveConnectionTester connectionTester;
    @Mock private ProbeLogMapper probeLogMapper;
    @Mock private TeamAccessGuard accessGuard;
    @Mock private ClockProvider clockProvider;

    private ProbeService service;

    @BeforeEach
    void setUp() {
        service = new ProbeService(connectionMapper, cryptoService, connectionTester, probeLogMapper,
                accessGuard, clockProvider);
    }

    @Test
    void probeAllRecordsUpAndDownWithLatencyAndSanitizedSummary() {
        ClusterConnection up = connection(1L, 10L, true);
        ClusterConnection down = connection(2L, 10L, true);
        ClusterConnection disabled = connection(3L, 10L, false);
        when(connectionMapper.findAll()).thenReturn(List.of(up, down, disabled));
        when(cryptoService.decrypt(10L, 1, "enc-1")).thenReturn("secret");
        when(cryptoService.decrypt(10L, 1, "enc-2")).thenReturn("secret2");
        when(connectionTester.probe("jdbc:hive2://127.0.0.1:10000/default", "hive", "secret"))
                .thenReturn(new HiveProbeResult(true, 12L, null));
        when(connectionTester.probe("jdbc:hive2://127.0.0.1:10000/default", "hive", "secret2"))
                .thenReturn(new HiveProbeResult(false, 34L,
                        "jdbc:hive2://127.0.0.1:10000/default;password=SuperSecret connection refused"));
        when(clockProvider.now()).thenReturn(NOW);

        assertThat(service.probeAll()).isEqualTo(2);
        verify(connectionTester, never()).probe(any(), any(), eq("secret2-disabled"));
        verify(cryptoService, never()).decrypt(eq(10L), eq(1), eq("enc-3"));

        ArgumentCaptor<ProbeLog> captor = ArgumentCaptor.forClass(ProbeLog.class);
        verify(probeLogMapper, times(2)).insert(captor.capture());
        ProbeLog upLog = captor.getAllValues().get(0);
        assertThat(upLog.getTeamId()).isEqualTo(10L);
        assertThat(upLog.getConnectionId()).isEqualTo(1L);
        assertThat(upLog.getStatus()).isEqualTo("UP");
        assertThat(upLog.getLatencyMs()).isEqualTo(12L);
        assertThat(upLog.getErrorSummary()).isNull();
        assertThat(upLog.getCheckedAt()).isEqualTo(NOW);

        ProbeLog downLog = captor.getAllValues().get(1);
        assertThat(downLog.getConnectionId()).isEqualTo(2L);
        assertThat(downLog.getStatus()).isEqualTo("DOWN");
        assertThat(downLog.getLatencyMs()).isEqualTo(34L);
        assertThat(downLog.getErrorSummary())
                .contains("jdbc:hive2://***")
                .contains("connection refused")
                .doesNotContain("SuperSecret")
                .doesNotContain("password=SuperSecret");
    }

    @Test
    void decryptionFailureDegradesToDownWithoutTouchingHiveOrLeakingCiphertext() {
        ClusterConnection conn = connection(1L, 10L, true);
        when(connectionMapper.findAll()).thenReturn(List.of(conn));
        when(cryptoService.decrypt(10L, 1, "enc-1"))
                .thenThrow(new DwmException(ErrorCode.INTERNAL_ERROR, "凭据解密失败"));
        when(clockProvider.now()).thenReturn(NOW);

        assertThat(service.probeAll()).isEqualTo(1);
        verifyNoInteractions(connectionTester);
        ArgumentCaptor<ProbeLog> captor = ArgumentCaptor.forClass(ProbeLog.class);
        verify(probeLogMapper).insert(captor.capture());
        ProbeLog log = captor.getValue();
        assertThat(log.getStatus()).isEqualTo("DOWN");
        assertThat(log.getLatencyMs()).isZero();
        assertThat(log.getErrorSummary()).isEqualTo("凭据解密失败");
        assertThat(log.getErrorSummary()).doesNotContain("enc-1");
    }

    @Test
    void testerExceptionDegradesToDown() {
        ClusterConnection conn = connection(1L, 10L, true);
        when(connectionMapper.findAll()).thenReturn(List.of(conn));
        when(cryptoService.decrypt(10L, 1, "enc-1")).thenReturn("plain");
        when(connectionTester.probe(any(), any(), any()))
                .thenThrow(new RuntimeException("boom password=abc"));
        when(clockProvider.now()).thenReturn(NOW);

        service.probeAll();
        ArgumentCaptor<ProbeLog> captor = ArgumentCaptor.forClass(ProbeLog.class);
        verify(probeLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("DOWN");
        assertThat(captor.getValue().getLatencyMs()).isZero();
        assertThat(captor.getValue().getErrorSummary()).isEqualTo("探活执行异常");
    }

    @Test
    void nullProbeResultDegradesToDown() {
        ClusterConnection conn = connection(1L, 10L, true);
        when(connectionMapper.findAll()).thenReturn(List.of(conn));
        when(cryptoService.decrypt(10L, 1, "enc-1")).thenReturn("plain");
        when(connectionTester.probe(any(), any(), any())).thenReturn(null);
        when(clockProvider.now()).thenReturn(NOW);

        service.probeAll();
        ArgumentCaptor<ProbeLog> captor = ArgumentCaptor.forClass(ProbeLog.class);
        verify(probeLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("DOWN");
        assertThat(captor.getValue().getErrorSummary()).isEqualTo("探活无结果");
        assertThat(captor.getValue().getErrorSummary()).doesNotContain("abc");
    }

    @Test
    void teamProbeListShowsUnknownForNeverProbedAndLatestForProbed() {
        ClusterConnection never = connection(1L, 10L, true);
        ClusterConnection probed = connection(2L, 10L, true);
        when(connectionMapper.findByTeam(10L)).thenReturn(List.of(never, probed));
        ProbeLog latest = new ProbeLog();
        latest.setConnectionId(2L);
        latest.setTeamId(10L);
        latest.setStatus("UP");
        latest.setLatencyMs(9L);
        latest.setCheckedAt(NOW);
        when(probeLogMapper.findLatestByConnection(1L)).thenReturn(null);
        when(probeLogMapper.findLatestByConnection(2L)).thenReturn(latest);

        List<MonitorViews.ProbeView> views = service.listTeamProbes(10L);
        verify(accessGuard).require(10L, TeamRole.VIEWER);
        assertThat(views).hasSize(2);
        assertThat(views.get(0).status()).isEqualTo("UNKNOWN");
        assertThat(views.get(0).checkedAt()).isNull();
        assertThat(views.get(1).status()).isEqualTo("UP");
        assertThat(views.get(1).latencyMs()).isEqualTo(9L);
        assertThat(views.get(1).checkedAt()).isEqualTo(NOW);
        assertThat(views.get(1).connectionName()).isEqualTo("conn-2");
    }

    @Test
    void sanitizerRemovesSecretsAndTruncatesLongSummaries() {
        assertThat(SensitiveTextSanitizer.sanitize(null)).isNull();
        assertThat(SensitiveTextSanitizer.sanitize("   ")).isNull();
        String sanitized = SensitiveTextSanitizer.sanitize(
                "Could not open client transport with JDBC Uri: jdbc:hive2://127.0.0.1:10000/default;user=hive;password=TopSecret: refused");
        assertThat(sanitized).doesNotContain("TopSecret").doesNotContain("hive2://127.0.0.1");
        assertThat(SensitiveTextSanitizer.sanitize("token=abc&secret=xyz")).doesNotContain("abc").doesNotContain("xyz");
        String longText = "x".repeat(500);
        String truncated = SensitiveTextSanitizer.sanitize(longText);
        assertThat(truncated).endsWith("...");
        assertThat(truncated.length()).isLessThanOrEqualTo(303);
    }

    private static ClusterConnection connection(Long id, Long teamId, boolean enabled) {
        ClusterConnection connection = new ClusterConnection();
        connection.setId(id);
        connection.setTeamId(teamId);
        connection.setName("conn-" + id);
        connection.setJdbcUrl("jdbc:hive2://127.0.0.1:10000/default");
        connection.setClusterRef("127.0.0.1:10000");
        connection.setUsername("hive");
        connection.setPasswordEnc("enc-" + id);
        connection.setKeyVersion(1);
        connection.setEnabled(enabled);
        return connection;
    }
}
