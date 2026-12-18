package com.dwm.execution;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ClockProvider;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.connection.ConnectionCryptoService;
import com.dwm.project.Project;
import com.dwm.project.ProjectMapper;
import com.dwm.repository.Repository;
import com.dwm.repository.RepositoryMapper;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamMemberMapper;
import com.dwm.team.TeamRole;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
class ExecutionDispatchIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");

    @Autowired private ExecutionService executionService;
    @Autowired private ExecutionTaskMapper taskMapper;
    @Autowired private ExecutionResultMapper resultMapper;
    @Autowired private ExecutionLockMapper lockMapper;
    @Autowired private ActiveStatementRegistry activeStatements;
    @Autowired private ResultCollector resultCollector;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private SysUserMapper userMapper;
    @Autowired private TeamMapper teamMapper;
    @Autowired private TeamMemberMapper memberMapper;
    @Autowired private ProjectMapper projectMapper;
    @Autowired private RepositoryMapper repositoryMapper;
    @Autowired private ClusterConnectionMapper connectionMapper;
    @Autowired private ConnectionCryptoService cryptoService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private DwmProperties properties;
    @Autowired private ExecutionWorker worker;

    @MockBean private ClockProvider clockProvider;
    @MockBean private HiveExecutionRunner hiveExecutionRunner;

    private final AtomicReference<Instant> current = new AtomicReference<>(NOW);
    private DispatchScheduler scheduler;
    private ThreadPoolTaskExecutor testExecutor;

    @BeforeEach
    void setUp() {
        current.set(NOW);
        jdbcTemplate.update("DELETE FROM dwm.execution_result");
        jdbcTemplate.update("DELETE FROM dwm.execution_lock");
        jdbcTemplate.update("DELETE FROM dwm.execution_task");
        when(clockProvider.now()).thenAnswer(invocation -> current.get());
        testExecutor = new ThreadPoolTaskExecutor();
        testExecutor.setCorePoolSize(2);
        testExecutor.setMaxPoolSize(2);
        // 队列容量必须 > 0：否则连续 dispatchOnce 时若上一任务的真实 worker 尚未归还线程，
        // 默认 AbortPolicy 会抛 RejectedExecutionException 并让 dispatchOnce 回滚返回 0（时序竞态）。
        // 并发上限仍由 core/max=2 与调度器配额控制，多余任务只会短暂排队并由 await* 等待执行完毕。
        testExecutor.setQueueCapacity(16);
        testExecutor.setThreadNamePrefix("dwm-test-exec-");
        testExecutor.setWaitForTasksToCompleteOnShutdown(true);
        testExecutor.initialize();
        scheduler = new DispatchScheduler(taskMapper, teamMapper, worker, testExecutor, clockProvider, properties);
    }

    @AfterEach
    void tearDown() {
        testExecutor.shutdown();
    }

    @Test
    void dispatchExecutesTaskStoresPreviewResultAndReleasesLocks() {
        Fixture f = fixture("ok");
        long taskId = submit(f, "SELECT * FROM " + f.db() + ".t");
        stubResult();

        assertThat(scheduler.dispatchOnce()).isEqualTo(1);
        awaitTerminal(taskId);

        assertThat(taskMapper.findById(taskId).getStatus()).isEqualTo("SUCCESS");
        DwmPrincipal ownerPrincipal = ExecutionTestSupport.principal(f.owner());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(ownerPrincipal, "", ownerPrincipal.getAuthorities()));
        try {
            ExecutionViews.ResultView view = executionService.result(f.team().getId(), taskId);
            assertThat(view.rowCount()).isEqualTo(2);
            assertThat(view.rows()).hasSize(2);
            assertThat(view.truncated()).isFalse();
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(lockMapper.findByHolder(taskId)).isEmpty();
        verify(hiveExecutionRunner).execute(any(ExecutionTask.class), any(ClusterConnection.class), anyList());
    }

    @Test
    void transientFailureRetriesOnceAfterBackoffButTimeoutDoesNotRetry() {
        Fixture f = fixture("rt");
        long taskId = submit(f, "SELECT * FROM " + f.db() + ".t");
        when(hiveExecutionRunner.execute(any(), any(), anyList()))
                .thenThrow(new HiveExecutionException(ErrorCode.INTERNAL_ERROR, "connection refused", true, false))
                .thenAnswer(invocation -> resultFor(invocation.getArgument(0)));

        assertThat(scheduler.dispatchOnce()).isEqualTo(1);
        awaitStatus(taskId, "QUEUED", 1);
        ExecutionTask retry = taskMapper.findById(taskId);
        assertThat(retry.getAttempt()).isEqualTo(1);
        assertThat(retry.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(30));

        current.set(NOW.plusSeconds(31));
        assertThat(scheduler.dispatchOnce()).isEqualTo(1);
        awaitTerminal(taskId);
        assertThat(taskMapper.findById(taskId).getStatus()).isEqualTo("SUCCESS");
        verify(hiveExecutionRunner, times(2)).execute(any(), any(), anyList());

        Fixture timeoutFixture = fixture("to");
        long timeoutTask = submit(timeoutFixture, "SELECT * FROM " + timeoutFixture.db() + ".t");
        doThrow(new HiveExecutionException(ErrorCode.TIMEOUT, "query timed out", false, true))
                .when(hiveExecutionRunner).execute(any(), any(), anyList());
        scheduler.dispatchOnce();
        awaitTerminal(timeoutTask);
        assertThat(taskMapper.findById(timeoutTask).getStatus()).isEqualTo("TIMEOUT");
        assertThat(taskMapper.findById(timeoutTask).getAttempt()).isZero();
    }

    @Test
    void lockWaitTimeoutFailsWithoutCallingHive() {
        Fixture f = fixture("lw");
        long taskId = submit(f, "SELECT * FROM " + f.db() + ".t");
        String lockKey = executionService.readLockKeys(taskMapper.findById(taskId)).get(0);
        lockMapper.insert(lockKey, "WRITE", 999L, NOW, NOW.plusSeconds(300));
        taskMapper.updateWaitIfQueued(taskId, "LOCK", NOW.minusSeconds(61));
        try {
            scheduler.dispatchOnce();
            awaitTerminal(taskId);
            ExecutionTask task = taskMapper.findById(taskId);
            assertThat(task.getStatus()).isEqualTo("FAILED");
            assertThat(task.getErrorCode()).isEqualTo(ErrorCode.LOCK_WAIT_TIMEOUT.name());
            verifyNoInteractions(hiveExecutionRunner);
        } finally {
            lockMapper.deleteByHolder(999L);
        }
    }

    @Test
    void pausedTeamKeepsWaitingWhileOtherTeamsAreUnaffected() {
        Fixture paused = fixture("pz");
        Fixture active = fixture("az");
        long pausedTask = submit(paused, "SELECT * FROM " + paused.db() + ".t");
        long activeTask = submit(active, "SELECT * FROM " + active.db() + ".t");
        stubResult();

        teamMapper.updatePaused(paused.team().getId(), true);
        int previous = properties.getExecution().getMaxConcurrent();
        properties.getExecution().setMaxConcurrent(1);
        try {
            assertThat(scheduler.dispatchOnce()).isEqualTo(1);
            assertThat(taskMapper.findById(pausedTask).getStatus()).isIn("QUEUED", "WAITING");
            assertThat(taskMapper.findById(pausedTask).getWaitReason()).isEqualTo("TEAM_PAUSED");
            awaitTerminal(activeTask);
            assertThat(taskMapper.findById(activeTask).getStatus()).isEqualTo("SUCCESS");
        } finally {
            properties.getExecution().setMaxConcurrent(previous);
            teamMapper.updatePaused(paused.team().getId(), false);
        }
    }

    @Test
    void roundRobinDispatchesFirstTaskOfEachTeamBeforeSecondTask() {
        Fixture a = fixture("ra");
        Fixture b = fixture("rb");
        long a1 = submit(a, "SELECT * FROM " + a.db() + ".t1");
        submit(a, "SELECT * FROM " + a.db() + ".t2");
        long b1 = submit(b, "SELECT * FROM " + b.db() + ".t1");
        submit(b, "SELECT * FROM " + b.db() + ".t2");
        CopyOnWriteArrayList<Long> invoked = new CopyOnWriteArrayList<>();
        when(hiveExecutionRunner.execute(any(), any(), anyList())).thenAnswer(invocation -> {
            ExecutionTask task = invocation.getArgument(0);
            invoked.add(task.getId());
            return resultFor(task);
        });

        int previous = properties.getExecution().getMaxConcurrent();
        properties.getExecution().setMaxConcurrent(2);
        try {
            assertThat(scheduler.dispatchOnce()).isEqualTo(2);
            long deadline = System.nanoTime() + 3_000_000_000L;
            while (invoked.size() < 2 && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertThat(invoked).containsExactlyInAnyOrder(a1, b1);
            // 等待后台 worker 真正结束并归还线程，避免与下一个用例的清理/断言交错
            awaitTerminal(a1);
            awaitTerminal(b1);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail(ex.getMessage());
        } finally {
            properties.getExecution().setMaxConcurrent(previous);
        }
    }

    @Test
    void cancelRunningWriteTaskCancelsStatementAndWarnsAboutPartialWrite() throws Exception {
        Fixture f = fixture("cn");
        long taskId = submit(f, "INSERT INTO " + f.db() + ".dst VALUES (1)");
        assertThat(taskMapper.markRunning(taskId, NOW)).isEqualTo(1);
        Statement statement = mock(Statement.class);
        activeStatements.register(taskId, statement);
        DwmPrincipal ownerPrincipal = ExecutionTestSupport.principal(f.owner());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(ownerPrincipal, "", ownerPrincipal.getAuthorities()));
        try {
            ExecutionViews.TaskView cancelled = executionService.cancel(f.team().getId(), taskId);
            verify(statement).cancel();
            assertThat(cancelled.status()).isEqualTo("CANCELLED");
            assertThat(cancelled.errorMessage()).contains("写入可能不完整，请校验目标表");
        } finally {
            SecurityContextHolder.clearContext();
            activeStatements.remove(taskId, statement);
        }
    }

    @Test
    void resultPreviewUsesPreviewLimitsWhileStoredRowsUseHardLimits() {
        DwmProperties.ResultProperties resultProperties = properties.getExecution().getResult();
        int hardRows = resultProperties.getMaxRows();
        int previewRows = resultProperties.getPreview().getMaxRows();
        resultProperties.setMaxRows(3);
        resultProperties.getPreview().setMaxRows(2);
        try {
            ExecutionResult stored = new ExecutionResult();
            stored.setTaskId(1L);
            stored.setRowLimit(3);
            stored.setColumns("[\"id\"]");
            stored.setRows("[{\"id\":1},{\"id\":2},{\"id\":3}]");
            ExecutionViews.ResultView view = resultCollector.preview(stored);
            assertThat(view.rowCount()).isEqualTo(3);
            assertThat(view.rows()).hasSize(2);
            assertThat(view.previewTruncated()).isTrue();
            assertThat(view.rowLimit()).isEqualTo(3);
        } finally {
            resultProperties.setMaxRows(hardRows);
            resultProperties.getPreview().setMaxRows(previewRows);
        }
    }

    private void stubResult() {
        when(hiveExecutionRunner.execute(any(), any(), anyList()))
                .thenAnswer(invocation -> resultFor(invocation.getArgument(0)));
    }

    private static ExecutionResult resultFor(ExecutionTask task) {
        ExecutionResult result = new ExecutionResult();
        result.setTaskId(task.getId());
        result.setColumns("[\"id\"]");
        result.setRows("[{\"id\":1},{\"id\":2}]");
        return result;
    }

    private long submit(Fixture f, String sql) {
        return executionService.submitInternal(new ExecutionSubmission(
                f.team().getId(), f.repository().getId(), f.connection().getId(), f.owner().getId(),
                sql, f.db(), false, false, null, null, null, 0)).id();
    }

    private void awaitTerminal(long taskId) {
        awaitStatus(taskId, null, -1);
    }

    private void awaitStatus(long taskId, String expectedStatus, int expectedAttempt) {
        try {
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (System.nanoTime() < deadline) {
                ExecutionTask task = taskMapper.findById(taskId);
                // worker 在 finish/重试状态落库之后还会在 finally 中释放锁；
                // 同时等待锁释放，确保该次 worker.run 已进入收尾，避免与下一次 dispatchOnce 竞态。
                boolean locksReleased = lockMapper.findByHolder(taskId).isEmpty();
                if (locksReleased && expectedStatus != null && task.getStatus().equals(expectedStatus)
                        && task.getAttempt() == expectedAttempt) {
                    return;
                }
                if (locksReleased && expectedStatus == null
                        && !List.of("QUEUED", "WAITING", "RUNNING").contains(task.getStatus())) {
                    return;
                }
                Thread.sleep(20);
            }
            ExecutionTask task = taskMapper.findById(taskId);
            fail("task " + taskId + " did not reach expected state: status=" + task.getStatus()
                    + ", error=" + task.getErrorCode() + ", message=" + task.getErrorMessage());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail(ex.getMessage());
        }
    }

    private Fixture fixture(String prefix) {
        String suffix = ExecutionTestSupport.suffix();
        SysUser owner = ExecutionTestSupport.user(userMapper, passwordEncoder,
                prefix + "-owner-" + suffix, "USER");
        Team team = ExecutionTestSupport.team(teamMapper, "t" + suffix, owner);
        ExecutionTestSupport.member(memberMapper, team, owner, TeamRole.OWNER);
        Project project = ExecutionTestSupport.project(projectMapper, team, "p" + suffix);
        ClusterConnection connection = ExecutionTestSupport.connection(connectionMapper, cryptoService,
                team, owner, "c" + suffix, "cluster-" + suffix);
        Repository repository = ExecutionTestSupport.repository(repositoryMapper, project,
                "r" + suffix, connection.getId());
        return new Fixture(owner, team, project, repository, connection, team.getCode() + "_dw");
    }

    private record Fixture(SysUser owner,
                           Team team,
                           Project project,
                           Repository repository,
                           ClusterConnection connection,
                           String db) {
    }
}
