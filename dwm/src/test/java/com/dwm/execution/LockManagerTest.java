package com.dwm.execution;

import com.dwm.common.ClockProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class LockManagerTest {

    private static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");
    private static final String KEY = "table:cluster-a:team_a_dw.t";

    @Autowired private LockManager lockManager;
    @Autowired private ExecutionLockMapper lockMapper;

    @MockBean private ClockProvider clockProvider;

    @BeforeEach
    void fixClock() {
        when(clockProvider.now()).thenReturn(NOW);
        lockMapper.deleteAll();
    }

    @Test
    void readLocksAreSharedButWritesAreExclusive() {
        assertThat(lockManager.acquire(1L, List.of(KEY), StatementType.READ)).isTrue();
        assertThat(lockManager.acquire(2L, List.of(KEY), StatementType.READ)).isTrue();
        assertThat(lockManager.acquire(3L, List.of(KEY), StatementType.WRITE)).isFalse();

        lockManager.release(1L);
        lockManager.release(2L);
        assertThat(lockManager.acquire(3L, List.of(KEY), StatementType.WRITE)).isTrue();
        assertThat(lockManager.acquire(4L, List.of(KEY), StatementType.READ)).isFalse();
    }

    @Test
    void globalWriteLockExcludesAllTableReadersAndWriters() {
        assertThat(lockManager.acquire(10L, List.of(LockManager.GLOBAL_WRITE), StatementType.WRITE)).isTrue();
        assertThat(lockManager.acquire(11L, List.of(KEY), StatementType.READ)).isFalse();
        assertThat(lockManager.acquire(12L, List.of("table:cluster-a:team_a_dw.other"), StatementType.WRITE)).isFalse();

        lockManager.release(10L);
        assertThat(lockManager.acquire(11L, List.of(KEY), StatementType.READ)).isTrue();
        assertThat(lockMapper.findByHolder(11L)).hasSize(1);
        assertThat(lockMapper.countTableLocks(12L)).isEqualTo(1);
        assertThat(lockManager.acquire(12L, List.of(LockManager.GLOBAL_WRITE), StatementType.WRITE)).isFalse();
    }

    @Test
    void heartbeatRefreshesExpiryAndCleanupRemovesExpiredHolders() {
        assertThat(lockManager.acquire(20L, List.of(KEY), StatementType.READ)).isTrue();
        Instant later = NOW.plusSeconds(9);
        when(clockProvider.now()).thenReturn(later);
        lockManager.heartbeatAll();

        List<ExecutionLock> locks = lockMapper.findByHolder(20L);
        assertThat(locks).hasSize(1);
        assertThat(locks.get(0).getHeartbeatAt()).isEqualTo(later);
        assertThat(locks.get(0).getExpiresAt()).isEqualTo(later.plusSeconds(30));

        lockMapper.insert(KEY, "READ", 99L, NOW, NOW.minusSeconds(1));
        assertThat(lockManager.cleanupExpired()).isEqualTo(1);
        assertThat(lockMapper.findByHolder(99L)).isEmpty();
        assertThat(lockMapper.findByHolder(20L)).hasSize(1);
    }

    @Test
    void waitTimeoutUsesReadWriteAndCumulativeBudgets() {
        assertThat(lockManager.waitTimedOut(NOW, StatementType.READ)).isFalse();
        when(clockProvider.now()).thenReturn(NOW.plusSeconds(61));
        assertThat(lockManager.waitTimedOut(NOW, StatementType.READ)).isTrue();
        assertThat(lockManager.waitTimedOut(NOW, StatementType.WRITE)).isFalse();
        when(clockProvider.now()).thenReturn(NOW.plusSeconds(301));
        assertThat(lockManager.waitTimedOut(NOW, StatementType.WRITE)).isTrue();
        assertThat(lockManager.waitTimedOut(NOW.minusSeconds(700), StatementType.WRITE)).isTrue();
    }

    @Test
    void acquisitionIsAllOrNothing() {
        assertThat(lockManager.acquire(30L, List.of(KEY, "table:cluster-a:team_a_dw.other"), StatementType.WRITE)).isTrue();
        assertThat(lockManager.acquire(31L,
                List.of("table:cluster-a:team_a_dw.other", "table:cluster-a:team_a_dw.third"),
                StatementType.WRITE)).isFalse();
        assertThat(lockMapper.findByHolder(31L)).isEmpty();
    }
}
