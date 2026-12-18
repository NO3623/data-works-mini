package com.dwm.monitor;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HeapPressureTrackerTest {

    private static final Instant T0 = Instant.parse("2026-12-18T12:00:00Z");

    private HeapPressureTracker tracker() {
        return new HeapPressureTracker(0.75, 0.90, Duration.ofSeconds(300));
    }

    @Test
    void warnStateOnlyAfterSustainedFiveMinutesAndResetsWhenBelowThreshold() {
        HeapPressureTracker tracker = tracker();

        HeapPressureSnapshot first = tracker.update("h1", HeapSample.of(800, 1000), T0);
        assertThat(first.level()).isEqualTo(HeapPressureLevel.NORMAL);
        assertThat(first.blocksReadDispatch()).isFalse();
        assertThat(tracker.allowReadDispatch("h1")).isTrue();

        // 299 秒仍未满 5 分钟
        assertThat(tracker.update("h1", HeapSample.of(800, 1000), T0.plusSeconds(299)).level())
                .isEqualTo(HeapPressureLevel.NORMAL);
        // 采样回落到阈值下，计时清零
        assertThat(tracker.update("h1", HeapSample.of(500, 1000), T0.plusSeconds(300)).level())
                .isEqualTo(HeapPressureLevel.NORMAL);
        // 重新开始计时
        assertThat(tracker.update("h1", HeapSample.of(800, 1000), T0.plusSeconds(301)).level())
                .isEqualTo(HeapPressureLevel.NORMAL);
        assertThat(tracker.update("h1", HeapSample.of(800, 1000), T0.plusSeconds(600)).level())
                .isEqualTo(HeapPressureLevel.NORMAL);
        // 持续满 300 秒进入 WARN，但不阻断只读派发
        HeapPressureSnapshot warn = tracker.update("h1", HeapSample.of(800, 1000), T0.plusSeconds(601));
        assertThat(warn.level()).isEqualTo(HeapPressureLevel.WARN);
        assertThat(warn.blocksReadDispatch()).isFalse();
        assertThat(tracker.allowReadDispatch("h1")).isTrue();
    }

    @Test
    void criticalBlocksReadDispatchImmediatelyAndRecoversAutomatically() {
        HeapPressureTracker tracker = tracker();

        HeapPressureSnapshot critical = tracker.update("h1", HeapSample.of(950, 1000), T0);
        assertThat(critical.level()).isEqualTo(HeapPressureLevel.CRITICAL);
        assertThat(critical.blocksReadDispatch()).isTrue();
        assertThat(critical.ratio()).isEqualTo(0.95);
        assertThat(tracker.allowReadDispatch("h1")).isFalse();

        // 回落到 0.8：解除阻断；因 WARN 计时从 T0 开始且未满 5 分钟，暂为 NORMAL
        HeapPressureSnapshot recovered = tracker.update("h1", HeapSample.of(800, 1000), T0.plusSeconds(10));
        assertThat(recovered.level()).isEqualTo(HeapPressureLevel.NORMAL);
        assertThat(recovered.blocksReadDispatch()).isFalse();
        assertThat(tracker.allowReadDispatch("h1")).isTrue();

        // 满 5 分钟后进入 WARN
        assertThat(tracker.update("h1", HeapSample.of(800, 1000), T0.plusSeconds(300)).level())
                .isEqualTo(HeapPressureLevel.WARN);

        // 完全恢复
        assertThat(tracker.update("h1", HeapSample.of(500, 1000), T0.plusSeconds(301)).level())
                .isEqualTo(HeapPressureLevel.NORMAL);
        assertThat(tracker.update("h1", HeapSample.of(800, 1000), T0.plusSeconds(400)).level())
                .isEqualTo(HeapPressureLevel.NORMAL);
    }

    @Test
    void thresholdBoundariesAreStrictlyGreaterThanConfiguredValues() {
        HeapPressureTracker tracker = tracker();

        // 恰好 0.75 不算 > 0.75
        assertThat(tracker.update("h1", HeapSample.of(750, 1000), T0).level())
                .isEqualTo(HeapPressureLevel.NORMAL);
        assertThat(tracker.update("h1", HeapSample.of(750, 1000), T0.plusSeconds(400)).level())
                .isEqualTo(HeapPressureLevel.NORMAL);

        // 恰好 0.90 不算 > 0.90，不触发停止派发
        HeapPressureSnapshot exact = tracker.update("h2", HeapSample.of(900, 1000), T0);
        assertThat(exact.level()).isEqualTo(HeapPressureLevel.NORMAL);
        assertThat(exact.blocksReadDispatch()).isFalse();
        assertThat(tracker.allowReadDispatch("h2")).isTrue();
    }

    @Test
    void unknownSampleDegradesToUnknownAndNeverBlocksDispatch() {
        HeapPressureTracker tracker = tracker();

        tracker.update("h1", HeapSample.of(950, 1000), T0);
        assertThat(tracker.allowReadDispatch("h1")).isFalse();

        HeapPressureSnapshot unknown = tracker.update("h1", HeapSample.unknown("HS2 堆探针不可达"), T0.plusSeconds(1));
        assertThat(unknown.level()).isEqualTo(HeapPressureLevel.UNKNOWN);
        assertThat(unknown.ratio()).isNull();
        assertThat(unknown.blocksReadDispatch()).isFalse();
        assertThat(unknown.reason()).isEqualTo("HS2 堆探针不可达");
        assertThat(tracker.allowReadDispatch("h1")).isTrue();

        // 不存在的 host 按 UNKNOWN 放行
        assertThat(tracker.allowReadDispatch("never-seen")).isTrue();
        assertThat(tracker.current("never-seen").level()).isEqualTo(HeapPressureLevel.UNKNOWN);

        // 无效堆数据也降级 UNKNOWN
        assertThat(HeapSample.of(100, 0).available()).isFalse();
        assertThat(HeapSample.of(-1, 100).available()).isFalse();
        assertThat(tracker.update("h2", HeapSample.of(100, 0), T0.plusSeconds(2)).level())
                .isEqualTo(HeapPressureLevel.UNKNOWN);
    }

    @Test
    void pressureStateIsIsolatedPerHostAndSnapshotsExposeDetails() {
        HeapPressureTracker tracker = tracker();

        tracker.update("h1", HeapSample.of(950, 1000), T0);
        tracker.update("h2", HeapSample.of(200, 1000), T0.plusSeconds(1));

        assertThat(tracker.allowReadDispatch("h1")).isFalse();
        assertThat(tracker.allowReadDispatch("h2")).isTrue();
        List<HeapPressureSnapshot> snapshots = tracker.snapshots();
        assertThat(snapshots).hasSize(2);
        assertThat(snapshots.get(0).host()).isEqualTo("h1");
        assertThat(snapshots.get(0).heapUsed()).isEqualTo(950);
        assertThat(snapshots.get(0).heapMax()).isEqualTo(1000);
        assertThat(snapshots.get(1).level()).isEqualTo(HeapPressureLevel.NORMAL);
        assertThat(HeapPressureService.hostOf("Host.Docker.Internal:10000")).isEqualTo("host.docker.internal");
        assertThat(HeapPressureService.hostOf("127.0.0.1")).isEqualTo("127.0.0.1");
        assertThat(HeapPressureService.hostOf(null)).isNull();
    }
}
