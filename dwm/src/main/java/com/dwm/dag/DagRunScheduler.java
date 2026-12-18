package com.dwm.dag;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 轮询推进活跃 DAG 运行；测试 profile 下 dwm.scheduler.enabled=false 时关闭，由测试手动推进。 */
@Component
@ConditionalOnProperty(prefix = "dwm.scheduler", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DagRunScheduler {

    private static final Logger log = LoggerFactory.getLogger(DagRunScheduler.class);

    private final DagRunCoordinator coordinator;

    public DagRunScheduler(DagRunCoordinator coordinator) {
        this.coordinator = coordinator;
    }

    @Scheduled(fixedDelay = 1000)
    public void scheduledAdvance() {
        try {
            coordinator.tick();
        } catch (Exception ex) {
            log.warn("DAG run advance failed: {}", ex.getMessage());
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void reconcileOnStartup() {
        try {
            coordinator.reconcileOnStartup();
        } catch (Exception ex) {
            log.warn("DAG startup reconciliation failed: {}", ex.getMessage());
        }
    }
}
