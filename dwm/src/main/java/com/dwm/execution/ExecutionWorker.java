package com.dwm.execution;

import com.dwm.common.ClockProvider;
import com.dwm.common.DwmException;
import com.dwm.common.DwmMetrics;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.security.AuditService;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Runs one already-dispatched task. Shared by manual and DAG-originated tasks. */
@Component
public class ExecutionWorker {

    private final ExecutionService executionService;
    private final ExecutionTaskMapper taskMapper;
    private final ExecutionResultMapper resultMapper;
    private final ClusterConnectionMapper connectionMapper;
    private final LockManager lockManager;
    private final HiveExecutionRunner runner;
    private final AuditService auditService;
    private final ClockProvider clockProvider;
    private final DwmProperties properties;
    private final DwmMetrics metrics;

    public ExecutionWorker(ExecutionService executionService,
                           ExecutionTaskMapper taskMapper,
                           ExecutionResultMapper resultMapper,
                           ClusterConnectionMapper connectionMapper,
                           LockManager lockManager,
                           HiveExecutionRunner runner,
                           AuditService auditService,
                           ClockProvider clockProvider,
                           DwmProperties properties,
                           DwmMetrics metrics) {
        this.executionService = executionService;
        this.taskMapper = taskMapper;
        this.resultMapper = resultMapper;
        this.connectionMapper = connectionMapper;
        this.lockManager = lockManager;
        this.runner = runner;
        this.auditService = auditService;
        this.clockProvider = clockProvider;
        this.properties = properties;
        this.metrics = metrics;
    }

    public void run(Long taskId) {
        ExecutionTask task = executionService.findTask(taskId);
        if (task == null || !"RUNNING".equalsIgnoreCase(task.getStatus())) {
            return;
        }
        StatementType type;
        try {
            type = StatementType.valueOf(task.getTaskType());
        } catch (IllegalArgumentException ex) {
            finish(task, "FAILED", ErrorCode.INVALID_SQL, "未知任务类型");
            return;
        }
        List<String> lockKeys = executionService.readLockKeys(task);
        try {
            if (!lockManager.acquire(taskId, lockKeys, type)) {
                onLockUnavailable(task, type);
                return;
            }
            recordWriteMutexWait(task, type);
            if (lockManager.waitTimedOut(task.getWaitSince(), type)) {
                lockManager.release(taskId);
                finish(task, "FAILED", ErrorCode.LOCK_WAIT_TIMEOUT, "累计等待锁超时");
                return;
            }
            ExecutionTask current = executionService.findTask(taskId);
            if (current == null || !"RUNNING".equalsIgnoreCase(current.getStatus())) {
                lockManager.release(taskId);
                return;
            }
            ClusterConnection connection = connectionMapper.findById(task.getConnectionId());
            if (connection == null || !connection.isEnabled()) {
                finish(task, "FAILED", ErrorCode.INTERNAL_ERROR, "执行连接不可用");
                return;
            }
            ExecutionResult result = runner.execute(task, connection, SqlScriptSplitter.split(task.getSqlText()));
            resultMapper.deleteByTaskId(taskId);
            resultMapper.insert(result);
            taskMapper.finish(taskId, "SUCCESS", null, null, clockProvider.now());
            auditService.record(task.getTeamId(), "HQL_EXECUTION_SUCCESS", "execution",
                    String.valueOf(taskId), "INFO", Map.of("taskType", type.name()));
        } catch (HiveExecutionException ex) {
            onExecutionFailure(task, ex);
        } catch (DwmException ex) {
            finish(task, "FAILED", ex.getErrorCode(), ex.getMessage());
        } catch (Exception ex) {
            finish(task, "FAILED", ErrorCode.INTERNAL_ERROR,
                    ex.getMessage() == null ? "执行失败" : ex.getMessage());
        } finally {
            lockManager.release(taskId);
        }
    }

    private void onLockUnavailable(ExecutionTask task, StatementType type) {
        if (lockManager.waitTimedOut(task.getWaitSince(), type)) {
            recordWriteMutexWait(task, type);
            finish(task, "FAILED", ErrorCode.LOCK_WAIT_TIMEOUT, "等待锁超时");
            return;
        }
        Instant waitSince = task.getWaitSince() == null ? clockProvider.now() : task.getWaitSince();
        taskMapper.updateStatus(task.getId(), "WAITING", "RUNNING");
        taskMapper.updateWaitIfQueued(task.getId(), "LOCK", waitSince);
    }

    private void onExecutionFailure(ExecutionTask task, HiveExecutionException ex) {
        boolean retryable = ex.isRetryable()
                && !ex.isTimeout()
                && task.getAttempt() < properties.getExecution().getMaxRetries();
        if (retryable) {
            Instant nextAttempt = clockProvider.now().plusSeconds(properties.getExecution().getRetryBackoffSec());
            taskMapper.markRetry(task.getId(), nextAttempt);
            metrics.recordRetry();
            auditService.record(task.getTeamId(), "HQL_RETRY_SCHEDULED", "execution",
                    String.valueOf(task.getId()), "WARN",
                    Map.of("attempt", task.getAttempt() + 1, "errorCode", ex.getErrorCode().name()));
            return;
        }
        String status = ex.isTimeout() ? "TIMEOUT" : "FAILED";
        finish(task, status, ex.getErrorCode(), ex.getMessage());
    }

    /** 写任务等待全局写锁的时长从 waitSince 起算，仅成功取锁或累计超时时记录一次。 */
    private void recordWriteMutexWait(ExecutionTask task, StatementType type) {
        if (type == StatementType.WRITE && task.getWaitSince() != null) {
            metrics.recordWriteMutexWait(Duration.between(task.getWaitSince(), clockProvider.now()));
        }
    }

    private void finish(ExecutionTask task, String status, ErrorCode errorCode, String message) {
        taskMapper.finish(task.getId(), status, errorCode == null ? null : errorCode.name(),
                message, clockProvider.now());
        auditService.record(task.getTeamId(), "HQL_EXECUTION_FAILED", "execution",
                String.valueOf(task.getId()), "ERROR",
                Map.of("status", status, "errorCode", errorCode == null ? "OK" : errorCode.name()));
    }
}
