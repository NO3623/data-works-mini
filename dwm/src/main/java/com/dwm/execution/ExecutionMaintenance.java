package com.dwm.execution;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "dwm.scheduler", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ExecutionMaintenance {

    private final LockManager lockManager;

    public ExecutionMaintenance(LockManager lockManager) {
        this.lockManager = lockManager;
    }

    @Scheduled(fixedDelayString = "${dwm.execution.lock-heartbeat-sec:10}000", initialDelayString = "10000")
    public void heartbeat() {
        lockManager.heartbeatAll();
    }

    @Scheduled(fixedDelayString = "${dwm.execution.lock-heartbeat-sec:10}000", initialDelayString = "15000")
    public void cleanupExpiredLocks() {
        lockManager.cleanupExpired();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void reconcileOnStartup() {
        lockManager.reconcileOnStartup();
    }
}
