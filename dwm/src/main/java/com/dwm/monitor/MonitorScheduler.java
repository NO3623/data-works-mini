package com.dwm.monitor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** dwm.scheduler.enabled=true 时按 dwm.monitor.probe-interval-sec（默认 30 秒）执行 JDBC 探活与堆压力采样。 */
@Component
@ConditionalOnProperty(prefix = "dwm.scheduler", name = "enabled", havingValue = "true", matchIfMissing = true)
public class MonitorScheduler {

    private static final Logger log = LoggerFactory.getLogger(MonitorScheduler.class);

    private final ProbeService probeService;
    private final HeapPressureService heapPressureService;

    public MonitorScheduler(ProbeService probeService, HeapPressureService heapPressureService) {
        this.probeService = probeService;
        this.heapPressureService = heapPressureService;
    }

    @Scheduled(fixedDelayString = "${dwm.monitor.probe-interval-sec:30}000", initialDelayString = "10000")
    public void scheduledMonitor() {
        try {
            probeService.probeAll();
        } catch (Exception ex) {
            log.warn("JDBC probe cycle failed: {}", ex.getClass().getSimpleName());
        }
        try {
            heapPressureService.pollAll();
        } catch (Exception ex) {
            log.warn("HS2 heap pressure poll failed: {}", ex.getClass().getSimpleName());
        }
    }
}
