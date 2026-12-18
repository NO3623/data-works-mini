package com.dwm.common;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 执行/锁关键路径埋点。指标名称按开发文档 §12.4：
 * dwm_hql_retry_total、dwm_lock_expired_total、dwm_hive_write_mutex_wait_seconds。
 */
@Component
public class DwmMetrics {

    private final Counter retryCounter;
    private final Counter lockExpiredCounter;
    private final Timer writeMutexWaitTimer;

    public DwmMetrics(MeterRegistry registry) {
        this.retryCounter = Counter.builder("dwm_hql_retry_total")
                .description("瞬时故障触发自动重试的次数")
                .register(registry);
        this.lockExpiredCounter = Counter.builder("dwm_lock_expired_total")
                .description("过期锁记录被回收的总数")
                .register(registry);
        this.writeMutexWaitTimer = Timer.builder("dwm_hive_write_mutex_wait_seconds")
                .description("写任务等待全局写锁的耗时")
                .register(registry);
    }

    public void recordRetry() {
        retryCounter.increment();
    }

    public void recordLockExpired(int expiredCount) {
        if (expiredCount > 0) {
            lockExpiredCounter.increment(expiredCount);
        }
    }

    public void recordWriteMutexWait(Duration wait) {
        if (wait != null && !wait.isNegative()) {
            writeMutexWaitTimer.record(wait);
        }
    }

    public double retryTotal() {
        return retryCounter.count();
    }

    public double lockExpiredTotal() {
        return lockExpiredCounter.count();
    }
}
