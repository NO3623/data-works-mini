package com.dwm.monitor;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ClockProvider;
import com.dwm.config.DwmProperties;
import com.dwm.common.ErrorCode;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.connection.ConnectionCryptoService;
import com.dwm.connection.HiveConnectionTester;
import com.dwm.connection.HiveProbeResult;
import com.dwm.dag.DagRun;
import com.dwm.dag.DagRunMapper;
import com.dwm.execution.DispatchScheduler;
import com.dwm.execution.ExecutionLockMapper;
import com.dwm.execution.ExecutionService;
import com.dwm.execution.ExecutionSubmission;
import com.dwm.execution.ExecutionTask;
import com.dwm.execution.ExecutionTaskMapper;
import com.dwm.execution.ExecutionViews;
import com.dwm.execution.ExecutionWorker;
import com.dwm.execution.HiveExecutionException;
import com.dwm.execution.HiveExecutionRunner;
import com.dwm.execution.LockManager;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamMember;
import com.dwm.team.TeamMemberMapper;
import com.dwm.team.TeamRole;
import com.dwm.team.TeamRoleResolver;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MonitorIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SysUserMapper userMapper;
    @Autowired private TeamMapper teamMapper;
    @Autowired private TeamMemberMapper memberMapper;
    @Autowired private TeamRoleResolver roleResolver;
    @Autowired private ClusterConnectionMapper connectionMapper;
    @Autowired private ConnectionCryptoService cryptoService;
    @Autowired private ExecutionService executionService;
    @Autowired private ExecutionTaskMapper taskMapper;
    @Autowired private ExecutionLockMapper lockMapper;
    @Autowired private ExecutionWorker executionWorker;
    @Autowired private LockManager lockManager;
    @Autowired private DagRunMapper dagRunMapper;
    @Autowired private ProbeService probeService;
    @Autowired private ProbeLogMapper probeLogMapper;
    @Autowired private HeapPressureService heapPressureService;
    @Autowired private MeterRegistry meterRegistry;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private DwmProperties properties;

    @MockBean private ClockProvider clockProvider;
    @MockBean private HiveConnectionTester hiveConnectionTester;
    @MockBean private Hs2HeapProbe heapProbe;
    @MockBean private HiveExecutionRunner hiveExecutionRunner;

    private final AtomicReference<Instant> current = new AtomicReference<>(NOW);

    @BeforeEach
    void setUp() {
        current.set(NOW);
        when(clockProvider.now()).thenAnswer(invocation -> current.get());
        jdbcTemplate.update("DELETE FROM dwm.probe_log");
        jdbcTemplate.update("DELETE FROM dwm.execution_result");
        jdbcTemplate.update("DELETE FROM dwm.execution_lock");
        jdbcTemplate.update("DELETE FROM dwm.execution_lock_gate");
        jdbcTemplate.update("DELETE FROM dwm.execution_task");
        jdbcTemplate.update("DELETE FROM dwm.dag_run_node");
        jdbcTemplate.update("DELETE FROM dwm.dag_run");
        jdbcTemplate.update("DELETE FROM dwm.audit_log");
        jdbcTemplate.update("DELETE FROM dwm.cluster_connection");
        // 重置堆压力单例状态机，避免测试方法之间的状态串扰
        heapPressureService.reset();
    }

    @AfterEach
    void tearDown() {
        properties.getMonitor().getHeap().setEnabled(true);
    }

    @Test
    void probesRecordStatusLatencyAndSanitizedSummaryAndRespectRoles() throws Exception {
        Fixture f = fixture("pr");
        ClusterConnection downConnection = addConnection(f.team, f.owner, "down-" + suffix(), "hive-down");
        when(hiveConnectionTester.probe(eq(f.connection.getJdbcUrl()), eq("hive"), any()))
                .thenReturn(new HiveProbeResult(true, 12L, null));
        when(hiveConnectionTester.probe(eq(f.connection.getJdbcUrl()), eq("hive-down"), any()))
                .thenReturn(new HiveProbeResult(false, 50L,
                        "jdbc:hive2://127.0.0.1:10000/default;password=ProbeSecret connection refused"));

        assertThat(probeService.probeAll()).isEqualTo(2);

        ProbeLog upLog = probeLogMapper.findLatestByConnection(f.connection.getId());
        assertThat(upLog.getStatus()).isEqualTo("UP");
        assertThat(upLog.getLatencyMs()).isEqualTo(12L);
        assertThat(upLog.getErrorSummary()).isNull();
        assertThat(upLog.getCheckedAt()).isEqualTo(NOW);
        assertThat(upLog.getTeamId()).isEqualTo(f.team.getId());

        ProbeLog downLog = probeLogMapper.findLatestByConnection(downConnection.getId());
        assertThat(downLog.getStatus()).isEqualTo("DOWN");
        assertThat(downLog.getLatencyMs()).isEqualTo(50L);
        assertThat(downLog.getCheckedAt()).isEqualTo(NOW);
        assertThat(downLog.getErrorSummary()).contains("jdbc:hive2://***").contains("connection refused")
                .doesNotContain("ProbeSecret");

        String teamProbes = mockMvc.perform(get("/teams/{teamId}/monitor/probes", f.team.getId())
                        .with(user(f.viewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(content().string(not(containsString("ProbeSecret"))))
                .andReturn().getResponse().getContentAsString();
        JsonNode probeArray = objectMapper.readTree(teamProbes).get("data");
        Map<Long, JsonNode> byConnection = new HashMap<>();
        probeArray.forEach(node -> byConnection.put(node.get("connectionId").asLong(), node));
        assertThat(byConnection.get(f.connection.getId()).get("status").asText()).isEqualTo("UP");
        assertThat(byConnection.get(f.connection.getId()).get("latencyMs").asLong()).isEqualTo(12L);
        assertThat(byConnection.get(downConnection.getId()).get("status").asText()).isEqualTo("DOWN");
        assertThat(byConnection.get(downConnection.getId()).get("errorSummary").asText())
                .doesNotContain("ProbeSecret");

        // 单连接最新探活
        mockMvc.perform(get("/teams/{teamId}/monitor/probes/{connectionId}",
                        f.team.getId(), f.connection.getId()).with(user(f.viewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UP"))
                .andExpect(jsonPath("$.data.latencyMs").value(12));

        // 非成员 404；跨团队连接 404
        mockMvc.perform(get("/teams/{teamId}/monitor/probes", f.team.getId())
                        .with(user(f.outsiderPrincipal)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEAM_RESOURCE_NOT_FOUND"));
        mockMvc.perform(get("/teams/{teamId}/monitor/probes/{connectionId}",
                        f.team.getId(), 9_999_999L).with(user(f.viewerPrincipal)))
                .andExpect(status().isNotFound());

        // 全局探活仅平台 ADMIN
        mockMvc.perform(get("/monitor/probes").with(user(f.viewerPrincipal)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(get("/monitor/probes").with(user(f.adminPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(content().string(not(containsString("ProbeSecret"))));
    }

    @Test
    void actuatorHiveGroupExistsAndReadinessDoesNotDependOnHive() throws Exception {
        Fixture f = fixture("hc");
        when(hiveConnectionTester.probe(eq(f.connection.getJdbcUrl()), eq("hive"), any()))
                .thenReturn(new HiveProbeResult(true, 5L, null));
        probeService.probeAll();

        mockMvc.perform(get("/actuator/health/hive"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.hive.status").value("UP"));

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(content().string(not(containsString("\"hive\""))));

        // Hive 探活 DOWN 时 hive 分组 DOWN，但 readiness 仍只依赖 readinessState,db
        when(hiveConnectionTester.probe(eq(f.connection.getJdbcUrl()), eq("hive"), any()))
                .thenReturn(new HiveProbeResult(false, 30L, "connection refused"));
        probeService.probeAll();

        mockMvc.perform(get("/actuator/health/hive"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.components.hive.status").value("DOWN"));
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.readinessState").doesNotExist())
                .andExpect(content().string(not(containsString("\"hive\""))));
    }

    @Test
    void overviewAggregatesStatsAndMetricsAndThresholdAlerts() throws Exception {
        Fixture f = fixture("ov");
        long teamId = f.team.getId();
        long connId = f.connection.getId();
        insertTask(teamId, connId, "READ", "RUNNING", null);
        insertTask(teamId, connId, "READ", "RUNNING", null);
        insertTask(teamId, connId, "WRITE", "RUNNING", null);
        insertTask(teamId, connId, "READ", "QUEUED", "GLOBAL_SLOT");
        insertTask(teamId, connId, "READ", "WAITING", "LOCK");
        insertTask(teamId, connId, "READ", "SUCCESS", null);

        // 一个卡住的 DAG 运行 + 一个刚启动的运行
        DagRun stuck = insertRun(teamId, "RUNNING", NOW.minusSeconds(1000));
        insertRun(teamId, "RUNNING", NOW.minusSeconds(10));

        // 两条跨团队拒绝审计
        for (int i = 0; i < 2; i++) {
            jdbcTemplate.update("INSERT INTO dwm.audit_log(team_id, actor_id, action, severity, detail) "
                    + "VALUES(?,?,?,?,?)", teamId, f.owner.getId(), "CROSS_TEAM_ACCESS_DENIED", "WARN", "{}");
        }

        // 过期锁回收与重试计数埋点
        lockMapper.insert("table:127.0.0.1:10000:" + f.db + ".expired", "READ", 888L,
                NOW.minusSeconds(120), NOW.minusSeconds(30));
        assertThat(lockManager.cleanupExpired()).isEqualTo(1);

        ExecutionViews.TaskView submitted = executionService.submitInternal(new ExecutionSubmission(
                teamId, null, connId, f.owner.getId(),
                "SELECT * FROM " + f.db + ".t_retry", f.db, false, false, null, null, null, 0));
        assertThat(taskMapper.markRunning(submitted.id(), NOW)).isEqualTo(1);
        when(hiveExecutionRunner.execute(any(), any(), anyList()))
                .thenThrow(new HiveExecutionException(ErrorCode.INTERNAL_ERROR, "connection refused", true, false));
        executionWorker.run(submitted.id());
        ExecutionTask retried = taskMapper.findById(submitted.id());
        assertThat(retried.getStatus()).isEqualTo("QUEUED");
        assertThat(retried.getAttempt()).isEqualTo(1);
        assertThat(retried.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(30));

        MvcResult overviewResult = mockMvc.perform(get("/teams/{teamId}/monitor/overview", teamId)
                        .with(user(f.viewerPrincipal)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = Json.data(overviewResult);
        assertThat(data.get("teamId").asLong()).isEqualTo(teamId);
        assertThat(data.get("activeTotal").asInt()).isEqualTo(3);
        assertThat(data.get("activeByType").get("READ").asInt()).isEqualTo(2);
        assertThat(data.get("activeByType").get("WRITE").asInt()).isEqualTo(1);
        assertThat(data.get("tasksByStatus").get("RUNNING").asInt()).isEqualTo(3);
        assertThat(data.get("tasksByStatus").get("QUEUED").asInt()).isEqualTo(2);
        assertThat(data.get("tasksByStatus").get("WAITING").asInt()).isEqualTo(1);
        assertThat(data.get("tasksByStatus").get("SUCCESS").asInt()).isEqualTo(1);
        assertThat(data.get("queueDepth").asInt()).isEqualTo(3);
        assertThat(data.get("queuedByTeam").get(String.valueOf(teamId)).asInt()).isEqualTo(3);
        assertThat(data.get("activeByTeam").get(String.valueOf(teamId)).asInt()).isEqualTo(3);
        assertThat(data.get("waitReasons").get("GLOBAL_SLOT").asInt()).isEqualTo(1);
        assertThat(data.get("waitReasons").get("LOCK").asInt()).isEqualTo(1);
        assertThat(data.get("retryTotal").asLong()).isEqualTo(1);
        assertThat(data.get("lockExpiredTotal").asLong()).isEqualTo(1);
        assertThat(data.get("dagStuckSeconds").asLong()).isEqualTo(1000);
        assertThat(data.get("dagStuckRuns")).hasSize(1);
        assertThat(data.get("dagStuckRuns").get(0).get("runId").asLong()).isEqualTo(stuck.getId());
        assertThat(data.get("dagStuckRuns").get(0).get("ageSeconds").asLong()).isEqualTo(1000);
        assertThat(data.get("crossTeamAccessDenied").asLong()).isEqualTo(2);
        assertThat(data.get("heapPressure")).hasSize(1);
        assertThat(data.get("heapPressure").get(0).get("level").asText()).isEqualTo("UNKNOWN");
        assertThat(data.get("heapPressure").get(0).get("blocksReadDispatch").asBoolean()).isFalse();
        assertThat(alertsOf(data)).hasSize(1);
        assertThat(alertsOf(data).get(0).get("type").asText()).isEqualTo("DAG_STUCK");
        assertThat(alertsOf(data).get(0).get("severity").asText()).isEqualTo("WARN");

        // 第 4 个活跃任务触发 “每团队活跃 > 3” 告警（阈值按最终裁定 >3）
        insertTask(teamId, connId, "READ", "RUNNING", null);
        MvcResult afterFourth = mockMvc.perform(get("/teams/{teamId}/monitor/overview", teamId)
                        .with(user(f.viewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activeTotal").value(4))
                .andExpect(jsonPath("$.data.activeByType.READ").value(3))
                .andExpect(jsonPath("$.data.activeByTeam." + teamId).value(4))
                .andReturn();
        JsonNode fourthData = Json.data(afterFourth);
        JsonNode teamAlert = alertOf(fourthData, "TEAM_ACTIVE_HIGH");
        assertThat(teamAlert).isNotNull();
        assertThat(teamAlert.get("severity").asText()).isEqualTo("WARN");
        assertThat(teamAlert.get("detail").get("teamId").asLong()).isEqualTo(teamId);
        assertThat(teamAlert.get("detail").get("active").asInt()).isEqualTo(4);
        assertThat(teamAlert.get("detail").get("threshold").asInt()).isEqualTo(3);

        // 非成员 404；全局概览仅 ADMIN
        mockMvc.perform(get("/teams/{teamId}/monitor/overview", teamId)
                        .with(user(f.outsiderPrincipal)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEAM_RESOURCE_NOT_FOUND"));
        mockMvc.perform(get("/monitor/overview").with(user(f.ownerPrincipal)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        MvcResult globalResult = mockMvc.perform(get("/monitor/overview").with(user(f.adminPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activeTotal").value(4))
                .andExpect(jsonPath("$.data.queueDepth").value(3))
                .andExpect(jsonPath("$.data.crossTeamAccessDenied").value(2))
                .andExpect(jsonPath("$.data.dagStuckSeconds").value(1000))
                .andReturn();
        assertThat(Json.data(globalResult).get("teamId").isNull()).isTrue();

        // Micrometer 指标接入
        Gauge active = meterRegistry.find("dwm_hql_active").gauge();
        assertThat(active).isNotNull();
        assertThat(active.value()).isEqualTo(4.0);
        Gauge readActive = meterRegistry.find("dwm_hql_active_by_type").tag("type", "read").gauge();
        Gauge writeActive = meterRegistry.find("dwm_hql_active_by_type").tag("type", "write").gauge();
        assertThat(readActive).isNotNull();
        assertThat(readActive.value()).isEqualTo(3.0);
        assertThat(writeActive).isNotNull();
        assertThat(writeActive.value()).isEqualTo(1.0);
        Gauge queueDepth = meterRegistry.find("dwm_hql_queue_depth").gauge();
        assertThat(queueDepth).isNotNull();
        assertThat(queueDepth.value()).isEqualTo(3.0);
        Counter retryCounter = meterRegistry.find("dwm_hql_retry_total").counter();
        assertThat(retryCounter).isNotNull();
        assertThat(retryCounter.count()).isEqualTo(1.0);
        Counter lockExpiredCounter = meterRegistry.find("dwm_lock_expired_total").counter();
        assertThat(lockExpiredCounter).isNotNull();
        assertThat(lockExpiredCounter.count()).isEqualTo(1.0);
        assertThat(meterRegistry.find("dwm_hive_write_mutex_wait_seconds").timer()).isNotNull();
        Gauge stuckGauge = meterRegistry.find("dwm_dag_stuck_seconds").gauge();
        assertThat(stuckGauge).isNotNull();
        assertThat(stuckGauge.value()).isEqualTo(1000.0);
    }

    @Test
    void heapPressureWarnsAfterFiveMinutesAndBlocksOnlyReadDispatchUntilRecovered() throws Exception {
        Fixture f = fixture("hp");
        when(heapProbe.sample(any(ClusterConnection.class))).thenReturn(new HeapSample(true, 800, 1000, null));

        assertThat(heapPressureService.pollAll()).extracting(HeapPressureSnapshot::level)
                .containsExactly(HeapPressureLevel.NORMAL);

        current.set(NOW.plusSeconds(300));
        assertThat(heapPressureService.pollAll()).extracting(HeapPressureSnapshot::level)
                .containsExactly(HeapPressureLevel.WARN);
        JsonNode warnOverview = Json.data(quietly(() -> mockMvc.perform(
                get("/teams/{teamId}/monitor/overview", f.team.getId()).with(user(f.viewerPrincipal)))
                .andExpect(status().isOk()).andReturn()));
        assertThat(warnOverview.get("heapPressure").get(0).get("level").asText()).isEqualTo("WARN");
        assertThat(warnOverview.get("heapPressure").get(0).get("blocksReadDispatch").asBoolean()).isFalse();
        JsonNode heapWarnAlert = alertOf(warnOverview, "HEAP_PRESSURE");
        assertThat(heapWarnAlert).isNotNull();
        assertThat(heapWarnAlert.get("severity").asText()).isEqualTo("WARN");

        // > 0.90：CRITICAL，停止派发只读
        when(heapProbe.sample(any(ClusterConnection.class))).thenReturn(HeapSample.of(950, 1000));
        current.set(NOW.plusSeconds(310));
        assertThat(heapPressureService.pollAll()).extracting(HeapPressureSnapshot::level)
                .containsExactly(HeapPressureLevel.CRITICAL);
        JsonNode criticalOverview = Json.data(quietly(() -> mockMvc.perform(
                get("/teams/{teamId}/monitor/overview", f.team.getId()).with(user(f.viewerPrincipal)))
                .andExpect(status().isOk()).andReturn()));
        assertThat(criticalOverview.get("heapPressure").get(0).get("blocksReadDispatch").asBoolean()).isTrue();
        assertThat(alertOf(criticalOverview, "HEAP_PRESSURE").get("severity").asText()).isEqualTo("CRITICAL");

        // 队列顺序 READ1, READ2, WRITE1：只读被拦并保留 HEAP_PRESSURE，写任务照常派发
        long read1 = insertTask(f.team.getId(), f.connection.getId(), "READ", "QUEUED", null);
        long read2 = insertTask(f.team.getId(), f.connection.getId(), "READ", "QUEUED", null);
        long write = insertTask(f.team.getId(), f.connection.getId(), "WRITE", "QUEUED", null);
        TaskExecutor executor = newExecutor();
        DispatchScheduler scheduler = new DispatchScheduler(taskMapper, teamMapper, mock(ExecutionWorker.class),
                executor, clockProvider, properties, heapPressureService);

        assertThat(scheduler.dispatchOnce()).isEqualTo(1);
        assertThat(taskMapper.findById(write).getStatus()).isEqualTo("RUNNING");
        assertThat(taskMapper.findById(read1).getStatus()).isEqualTo("QUEUED");
        assertThat(taskMapper.findById(read1).getWaitReason()).isEqualTo("HEAP_PRESSURE");
        assertThat(taskMapper.findById(read1).getWaitSince()).isNotNull();
        assertThat(taskMapper.findById(read2).getStatus()).isEqualTo("QUEUED");
        assertThat(taskMapper.findById(read2).getWaitReason()).isEqualTo("HEAP_PRESSURE");

        // 压力恢复后自动继续派发只读任务
        when(heapProbe.sample(any(ClusterConnection.class))).thenReturn(HeapSample.of(100, 1000));
        current.set(NOW.plusSeconds(320));
        assertThat(heapPressureService.pollAll()).extracting(HeapPressureSnapshot::level)
                .containsExactly(HeapPressureLevel.NORMAL);
        taskMapper.finish(write, "SUCCESS", null, null, current.get());
        assertThat(scheduler.dispatchOnce()).isEqualTo(1);
        ExecutionTask read1After = taskMapper.findById(read1);
        assertThat(read1After.getStatus()).isEqualTo("RUNNING");
        assertThat(read1After.getWaitReason()).isNull();
        ExecutionTask read2After = taskMapper.findById(read2);
        assertThat(read2After.getStatus()).isEqualTo("QUEUED");
        assertThat(read2After.getWaitReason()).isEqualTo("GLOBAL_SLOT");

        taskMapper.finish(read1, "SUCCESS", null, null, current.get());
        assertThat(scheduler.dispatchOnce()).isEqualTo(1);
        assertThat(taskMapper.findById(read2).getStatus()).isEqualTo("RUNNING");
    }

    @Test
    void unknownOrDisabledHeapProbeNeverBlocksReadDispatch() {
        Fixture f = fixture("hk");
        when(heapProbe.sample(any(ClusterConnection.class))).thenReturn(HeapSample.unknown("unreachable"));
        assertThat(heapPressureService.pollAll()).extracting(HeapPressureSnapshot::level)
                .containsExactly(HeapPressureLevel.UNKNOWN);

        long read = insertTask(f.team.getId(), f.connection.getId(), "READ", "QUEUED", null);
        TaskExecutor executor = newExecutor();
        DispatchScheduler scheduler = new DispatchScheduler(taskMapper, teamMapper, mock(ExecutionWorker.class),
                executor, clockProvider, properties, heapPressureService);
        assertThat(scheduler.dispatchOnce()).isEqualTo(1);
        ExecutionTask dispatched = taskMapper.findById(read);
        assertThat(dispatched.getStatus()).isEqualTo("RUNNING");
        assertThat(heapPressureService.allowReadDispatch(dispatched)).isTrue();

        // 探针关闭：不采样也不阻塞
        clearInvocations(heapProbe);
        properties.getMonitor().getHeap().setEnabled(false);
        heapPressureService.pollAll();
        verifyNoInteractions(heapProbe);
        assertThat(heapPressureService.allowReadDispatch(dispatched)).isTrue();
    }

    @Test
    void opsRunbooksAndConfirmedActionsOnlyWriteAudit() throws Exception {
        Fixture f = fixture("op");
        String teamId = String.valueOf(f.team.getId());

        mockMvc.perform(get("/teams/{teamId}/ops/runbooks", f.team.getId()).with(user(f.viewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.commandsDisplayOnly").value(true))
                .andExpect(jsonPath("$.data.runbooks.length()").value(6))
                .andExpect(content().string(containsString("hive-container-down")))
                .andExpect(content().string(containsString("warehouse-cleanup")));
        mockMvc.perform(get("/teams/{teamId}/ops/runbooks", f.team.getId()).with(user(f.outsiderPrincipal)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEAM_RESOURCE_NOT_FOUND"));

        // VIEWER 不能提交运维动作
        mockMvc.perform(post("/teams/{teamId}/ops/actions", f.team.getId())
                        .with(user(f.viewerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"CLEAN_WAREHOUSE\",\"confirm\":true,\"note\":\"clean\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));

        // 缺 confirm / confirm=false：400 且不写审计
        mockMvc.perform(post("/teams/{teamId}/ops/actions", f.team.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"CLEAN_WAREHOUSE\",\"note\":\"清理废弃分区\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OPS_CONFIRM_REQUIRED"))
                .andExpect(jsonPath("$.message").value(containsString("confirm=true")));
        mockMvc.perform(post("/teams/{teamId}/ops/actions", f.team.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"RESTART_HIVE\",\"confirm\":false,\"note\":\"重启\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OPS_CONFIRM_REQUIRED"));
        assertThat(auditCount(f.team.getId(), "OPS_ACTION_REQUESTED")).isZero();

        // confirm=true：只写 WARN 审计，不执行任何命令
        MvcResult actionResult = mockMvc.perform(post("/teams/{teamId}/ops/actions", f.team.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"CLEAN_WAREHOUSE\",\"confirm\":true,"
                                + "\"note\":\"清理废弃分区\",\"target\":\"warehouse/team_a\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.action").value("CLEAN_WAREHOUSE"))
                .andExpect(jsonPath("$.data.auditRecorded").value(true))
                .andExpect(jsonPath("$.data.executed").value(false))
                .andExpect(jsonPath("$.data.severity").value("WARN"))
                .andExpect(jsonPath("$.data.message").value("已记录审计，需人工执行"))
                .andExpect(jsonPath("$.data.guidance").value(containsString("人工")))
                .andReturn();
        JsonNode actionData = Json.data(actionResult);
        assertThat(actionData.get("guidance").asText()).contains("docker.sock");
        assertThat(actionData.get("requestedAt").asText()).isEqualTo(NOW.toString());

        assertThat(auditCount(f.team.getId(), "OPS_ACTION_REQUESTED")).isEqualTo(1L);
        List<String> details = jdbcTemplate.query(
                "SELECT detail FROM dwm.audit_log WHERE team_id = ? AND action = 'OPS_ACTION_REQUESTED' ORDER BY id",
                (rs, rowNum) -> rs.getString(1), f.team.getId());
        assertThat(details).hasSize(1);
        JsonNode detail = objectMapper.readTree(details.get(0));
        assertThat(detail.get("action").asText()).isEqualTo("CLEAN_WAREHOUSE");
        assertThat(detail.get("note").asText()).isEqualTo("清理废弃分区");
        assertThat(detail.get("requestedAt").asText()).isEqualTo(NOW.toString());
        assertThat(detail.get("executed").asBoolean()).isFalse();
        assertThat(detail.get("manualRequired").asBoolean()).isTrue();
        assertThat(detail.get("operatorId").asLong()).isEqualTo(f.owner.getId());
        assertThat(detail.get("target").asText()).isEqualTo("warehouse/team_a");

        Map<String, Object> auditRow = jdbcTemplate.queryForMap(
                "SELECT actor_id, resource_type, resource_id, severity FROM dwm.audit_log "
                        + "WHERE team_id = ? AND action = 'OPS_ACTION_REQUESTED' ORDER BY id LIMIT 1", f.team.getId());
        assertThat(((Number) auditRow.get("actor_id")).longValue()).isEqualTo(f.owner.getId());
        assertThat(auditRow.get("resource_type")).isEqualTo("ops");
        assertThat(auditRow.get("resource_id")).isEqualTo("CLEAN_WAREHOUSE");
        assertThat(auditRow.get("severity")).isEqualTo("WARN");
        // 其余危险动作同样支持留痕
        mockMvc.perform(post("/teams/{teamId}/ops/actions", f.team.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"BACKUP_DATABASE\",\"confirm\":true,\"note\":\"发版前备份\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.action").value("BACKUP_DATABASE"))
                .andExpect(jsonPath("$.data.executed").value(false));
        assertThat(auditCount(f.team.getId(), "OPS_ACTION_REQUESTED")).isEqualTo(2L);
    }

    // ---------------------------------------------------------------------

    private Fixture fixture(String prefix) {
        String suffix = suffix();
        SysUser owner = createUser(prefix + "-o-" + suffix, "USER");
        SysUser viewer = createUser(prefix + "-v-" + suffix, "USER");
        SysUser outsider = createUser(prefix + "-x-" + suffix, "USER");
        SysUser admin = createUser(prefix + "-a-" + suffix, "ADMIN");
        Team team = new Team();
        team.setCode("t" + suffix);
        team.setName("t" + suffix);
        team.setCreatedBy(owner.getId());
        teamMapper.insert(team);
        member(team, owner, TeamRole.OWNER);
        member(team, viewer, TeamRole.VIEWER);
        ClusterConnection connection = addConnection(team, owner, "c" + suffix, "hive");
        return new Fixture(owner, viewer, outsider, admin,
                principal(owner), principal(viewer), principal(outsider), principal(admin),
                team, connection, team.getCode() + "_dw");
    }

    private ClusterConnection addConnection(Team team, SysUser owner, String name, String username) {
        ClusterConnection connection = new ClusterConnection();
        connection.setTeamId(team.getId());
        connection.setName(name);
        connection.setJdbcUrl("jdbc:hive2://127.0.0.1:10000/default");
        connection.setClusterRef("127.0.0.1:10000");
        connection.setUsername(username);
        connection.setPasswordEnc(cryptoService.encrypt(team.getId(), 1, "secret"));
        connection.setKeyVersion(1);
        connection.setEnabled(true);
        connection.setMaxConcurrency(1);
        connection.setCreatedBy(owner.getId());
        connection.setUpdatedBy(owner.getId());
        connectionMapper.insert(connection);
        return connection;
    }

    private long insertTask(Long teamId, Long connectionId, String type, String status, String waitReason) {
        ExecutionTask task = new ExecutionTask();
        task.setTeamId(teamId);
        task.setConnectionId(connectionId);
        task.setSubmitterId(1L);
        task.setSqlText("SELECT 1");
        task.setTaskType(type);
        task.setStatus(status);
        task.setWaitReason(waitReason);
        if (waitReason != null) {
            task.setWaitSince(NOW);
        }
        task.setAttempt(0);
        task.setLockKeys("[]");
        task.setParserMode("LEXICAL_FALLBACK");
        taskMapper.insert(task);
        return task.getId();
    }

    private DagRun insertRun(Long teamId, String status, Instant startedAt) {
        DagRun run = new DagRun();
        run.setDagId(100L + teamId);
        run.setDagVersion(1);
        run.setTeamId(teamId);
        run.setRepositoryId(1L);
        run.setGraphSnapshot("{}");
        run.setStatus("QUEUED");
        run.setParams("{}");
        dagRunMapper.insert(run);
        dagRunMapper.updateStatus(run.getId(), status, startedAt, null);
        return run;
    }

    /**
     * 确定性同步执行器：DispatchScheduler 在 dispatchOnce 的调用线程内直接执行 worker.run（mock 空操作），
     * 避免异步线程池在连续 dispatchOnce 时因上一次 mock 调用尚未返回而被 AbortPolicy 拒绝
     * （RejectedExecutionException 会让 dispatchOnce 回滚状态并返回 0，造成偶发失败）。
     * 任务状态仍完全由测试手动 finish/断言控制。
     */
    private TaskExecutor newExecutor() {
        return new SyncTaskExecutor();
    }

    private long auditCount(Long teamId, String action) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM dwm.audit_log WHERE team_id = ? AND action = ?",
                Long.class, teamId, action);
        return count == null ? 0L : count;
    }

    private SysUser createUser(String username, String globalRole) {
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode("Pass@123"));
        user.setDisplayName(username);
        user.setEnabled(true);
        user.setGlobalRole(globalRole);
        user.setAuthSource("LOCAL");
        userMapper.insert(user);
        return user;
    }

    private void member(Team team, SysUser user, TeamRole role) {
        TeamMember member = new TeamMember();
        member.setTeamId(team.getId());
        member.setUserId(user.getId());
        member.setTeamRole(role.name());
        memberMapper.insert(member);
        roleResolver.evict(user.getId());
    }

    private static DwmPrincipal principal(SysUser user) {
        return new DwmPrincipal(user.getId(), user.getUsername(), user.getGlobalRole(), user.getAuthSource());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private static List<JsonNode> alertsOf(JsonNode data) {
        List<JsonNode> alerts = new ArrayList<>();
        data.get("alerts").forEach(alerts::add);
        return alerts;
    }

    private static JsonNode alertOf(JsonNode data, String type) {
        for (JsonNode alert : data.get("alerts")) {
            if (type.equals(alert.get("type").asText())) {
                return alert;
            }
        }
        return null;
    }

    private static <T> T quietly(ThrowingSupplier<T> supplier) {
        try {
            return supplier.get();
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get() throws Exception;
    }

    private record Fixture(SysUser owner, SysUser viewer, SysUser outsider, SysUser admin,
                           DwmPrincipal ownerPrincipal, DwmPrincipal viewerPrincipal,
                           DwmPrincipal outsiderPrincipal, DwmPrincipal adminPrincipal,
                           Team team, ClusterConnection connection, String db) {
    }

    private static final class Json {
        private static final ObjectMapper MAPPER = new ObjectMapper();

        static JsonNode data(MvcResult result) throws Exception {
            return MAPPER.readTree(result.getResponse().getContentAsString()).get("data");
        }
    }
}
