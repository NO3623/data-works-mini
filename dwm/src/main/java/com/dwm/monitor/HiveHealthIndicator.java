package com.dwm.monitor;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Actuator 健康分组 hive 的独立指示器（Bean 名 hiveHealthIndicator → 组件名 hive）。
 * 只读取启用连接的最新探活记录（不发起网络请求、不阻塞），readiness 分组保持 readinessState,db 不变。
 */
@Component("hiveHealthIndicator")
public class HiveHealthIndicator implements HealthIndicator {

    private final ProbeService probeService;

    public HiveHealthIndicator(ProbeService probeService) {
        this.probeService = probeService;
    }

    @Override
    public Health health() {
        List<MonitorViews.ProbeView> probes = probeService.latestEnabledProbes();
        if (probes.isEmpty()) {
            return Health.unknown()
                    .withDetail("reason", "未登记启用的连接")
                    .build();
        }
        long up = 0;
        long down = 0;
        long unprobed = 0;
        for (MonitorViews.ProbeView probe : probes) {
            if ("UP".equals(probe.status())) {
                up++;
            } else if ("DOWN".equals(probe.status())) {
                down++;
            } else {
                unprobed++;
            }
        }
        Health.Builder builder;
        if (down > 0) {
            builder = Health.down();
        } else if (up > 0) {
            builder = Health.up();
        } else {
            builder = Health.unknown().withDetail("reason", "尚未完成探活");
        }
        return builder
                .withDetail("enabledConnections", probes.size())
                .withDetail("up", up)
                .withDetail("down", down)
                .withDetail("unprobed", unprobed)
                .build();
    }
}
