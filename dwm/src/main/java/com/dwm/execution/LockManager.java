package com.dwm.execution;

import com.dwm.common.ClockProvider;
import com.dwm.common.DwmMetrics;
import com.dwm.config.DwmProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Row-based table locks in PostgreSQL. No advisory locks and no JVM-wide mutex:
 * {@code execution_lock_gate} rows are locked with SELECT ... FOR UPDATE so
 * acquisitions are serialized by the database itself.
 */
@Service
public class LockManager {

    public static final String GLOBAL_WRITE = "GLOBAL:WRITE";

    private final ExecutionLockMapper lockMapper;
    private final ExecutionTaskMapper taskMapper;
    private final ClockProvider clockProvider;
    private final DwmProperties properties;
    private final DwmMetrics metrics;

    public LockManager(ExecutionLockMapper lockMapper,
                       ExecutionTaskMapper taskMapper,
                       ClockProvider clockProvider,
                       DwmProperties properties,
                       DwmMetrics metrics) {
        this.lockMapper = lockMapper;
        this.taskMapper = taskMapper;
        this.clockProvider = clockProvider;
        this.properties = properties;
        this.metrics = metrics;
    }

    @Transactional
    public boolean acquire(Long holder, List<String> lockKeys, StatementType type) {
        List<String> sorted = distinctSorted(lockKeys);
        if (sorted.isEmpty()) {
            return true;
        }
        Instant now = clockProvider.now();
        deleteExpiredInternal(now);
        List<String> acquired = new ArrayList<>();
        try {
            for (String key : sorted) {
                if (!acquireOne(key, holder, type, now)) {
                    releaseInternal(holder);
                    return false;
                }
                acquired.add(key);
            }
            return true;
        } catch (RuntimeException ex) {
            for (String key : acquired) {
                lockMapper.deleteByHolder(holder);
                break;
            }
            throw ex;
        }
    }

    @Transactional
    public void release(Long holder) {
        releaseInternal(holder);
    }

    @Transactional
    public void heartbeatAll() {
        Instant now = clockProvider.now();
        Instant expiresAt = now.plus(expiryDuration());
        lockMapper.heartbeatAll(now, expiresAt);
    }

    @Transactional
    public int cleanupExpired() {
        return deleteExpiredInternal(clockProvider.now());
    }

    /** Startup reconciliation: no live worker can still own a RUNNING task. */
    @Transactional
    public void reconcileOnStartup() {
        taskMapper.interruptRunning(clockProvider.now());
        lockMapper.deleteAll();
    }

    public boolean waitTimedOut(Instant waitSince, StatementType type) {
        if (waitSince == null) {
            return false;
        }
        DwmProperties.ExecutionProperties execution = properties.getExecution();
        long typeLimit = type == StatementType.WRITE
                ? execution.getLockWaitWriteSec()
                : execution.getLockWaitSec();
        long limit = Math.min(typeLimit, execution.getLockWaitTotalSec());
        return !clockProvider.now().isBefore(waitSince.plusSeconds(limit));
    }

    private boolean acquireOne(String key, Long holder, StatementType type, Instant now) {
        lockMapper.insertGate(key, now);
        if (lockMapper.lockGateForUpdate(key) == null) {
            return false;
        }
        if (GLOBAL_WRITE.equalsIgnoreCase(key)) {
            if (lockMapper.countTableLocks(holder) > 0) {
                return false;
            }
        } else if (lockMapper.countGlobalWriteLocks(holder) > 0) {
            return false;
        }
        int conflicts = type == StatementType.WRITE
                ? lockMapper.countAnyConflicts(key, holder)
                : lockMapper.countWriteConflicts(key, holder);
        if (conflicts > 0) {
            return false;
        }
        return lockMapper.insert(key, type.name(), holder, now, now.plus(expiryDuration())) == 1;
    }

    private int deleteExpiredInternal(Instant now) {
        int deleted = lockMapper.deleteExpired(now);
        metrics.recordLockExpired(deleted);
        return deleted;
    }

    private void releaseInternal(Long holder) {
        lockMapper.deleteByHolder(holder);
    }

    private Duration expiryDuration() {
        return Duration.ofSeconds(properties.getExecution().getLockHeartbeatSec()).multipliedBy(3);
    }

    private static List<String> distinctSorted(List<String> lockKeys) {
        if (lockKeys == null || lockKeys.isEmpty()) {
            return List.of();
        }
        return lockKeys.stream()
                .filter(key -> key != null && !key.isBlank())
                .map(key -> key.toLowerCase(java.util.Locale.ROOT))
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
    }
}
