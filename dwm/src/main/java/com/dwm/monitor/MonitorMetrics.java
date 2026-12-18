package com.dwm.monitor;

import com.dwm.common.ClockProvider;
import com.dwm.config.DwmProperties;
import com.dwm.dag.DagRunService;
import com.dwm.execution.ExecutionService;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * 注册基于现有统计的 Gauge 指标（§12.4）：
 * dwm_hql_active、dwm_hql_active_by_type{type=read|write}、dwm_hql_queue_depth、dwm_dag_stuck_seconds。
 * 计数器指标 dwm_hql_retry_total / dwm_lock_expired_total / dwm_hive_write_mutex_wait_seconds
 * 在 common.DwmMetrics 中注册并由执行/锁关键路径埋点。
 */
@Component
public class MonitorMetrics {

    public MonitorMetrics(MeterRegistry registry,
                          ExecutionService executionService,
                          DagRunService dagRunService,
                          ClockProvider clockProvider,
                          DwmProperties properties) {
        Gauge.builder("dwm_hql_active", executionService, ExecutionService::runningCount)
                .description("当前运行中的 HQL 任务数")
                .register(registry);
        Gauge.builder("dwm_hql_active_by_type", executionService,
                        service -> service.runningByType().getOrDefault("READ", 0))
                .description("按类型统计的运行中 HQL 任务数")
                .tag("type", "read")
                .register(registry);
        Gauge.builder("dwm_hql_active_by_type", executionService,
                        service -> service.runningByType().getOrDefault("WRITE", 0))
                .description("按类型统计的运行中 HQL 任务数")
                .tag("type", "write")
                .register(registry);
        Gauge.builder("dwm_hql_queue_depth", executionService, ExecutionService::queueDepth)
                .description("当前排队（QUEUED + WAITING）任务数")
                .register(registry);
        Gauge.builder("dwm_dag_stuck_seconds", dagRunService,
                        service -> DagStuckCalculator.maxStuckSeconds(
                                service.activeRunsForMonitor(), clockProvider.now(),
                                properties.getMonitor().getDagStuckSec()))
                .description("最久卡住 DAG 运行的时长（秒），无卡住时为 0")
                .register(registry);
    }
}
