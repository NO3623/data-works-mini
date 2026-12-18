package com.dwm.monitor;

import com.dwm.dag.DagRun;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * DAG 卡住判定：活跃运行（QUEUED/RUNNING）自启动时间起超过阈值（默认 900 秒）视为 stuck；
 * PAUSED 运行不计入（不自动推进是预期状态）。返回值为卡住时长（秒），用于指标与概览。
 */
public final class DagStuckCalculator {

    private DagStuckCalculator() {
    }

    public static long ageSeconds(DagRun run, Instant now) {
        if (run == null || now == null) {
            return 0L;
        }
        Instant base = run.getStartedAt() != null ? run.getStartedAt() : run.getCreatedAt();
        if (base == null) {
            return 0L;
        }
        return Math.max(0L, Duration.between(base, now).getSeconds());
    }

    public static long maxStuckSeconds(List<DagRun> runs, Instant now, long thresholdSec) {
        long max = 0L;
        if (runs == null) {
            return 0L;
        }
        for (DagRun run : runs) {
            long age = ageSeconds(run, now);
            if (age > thresholdSec && age > max) {
                max = age;
            }
        }
        return max;
    }

    public static List<MonitorViews.StuckRunView> stuckRuns(List<DagRun> runs, Instant now, long thresholdSec,
                                                            Long teamId) {
        List<MonitorViews.StuckRunView> stuck = new ArrayList<>();
        if (runs == null) {
            return stuck;
        }
        for (DagRun run : runs) {
            if (teamId != null && !teamId.equals(run.getTeamId())) {
                continue;
            }
            long age = ageSeconds(run, now);
            if (age > thresholdSec) {
                stuck.add(new MonitorViews.StuckRunView(run.getId(), run.getDagId(), run.getStatus(), age));
            }
        }
        stuck.sort(Comparator.comparingLong(MonitorViews.StuckRunView::ageSeconds).reversed()
                .thenComparing(MonitorViews.StuckRunView::runId));
        return stuck;
    }
}
