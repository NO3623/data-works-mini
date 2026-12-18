package com.dwm.monitor;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 纯逻辑堆压力状态机（按 HS2 主机隔离），阈值与持续时间由调用方传入，便于用可替换时钟单测。
 *
 * <ul>
 *   <li>ratio &gt; blockThreshold(0.90)：立即 CRITICAL 并停止派发只读任务；</li>
 *   <li>ratio &gt; warnThreshold(0.75)：持续 warnDuration(5 分钟) 后进入 WARN 告警态；</li>
 *   <li>ratio 回落到阈值以下：自动恢复 NORMAL（解除只读派发保护）；</li>
 *   <li>采样未知/探针不可达/探针关闭：UNKNOWN，不阻塞派发。</li>
 * </ul>
 */
public final class HeapPressureTracker {

    private final double warnThreshold;
    private final double blockThreshold;
    private final Duration warnDuration;
    private final Map<String, HostState> states = new ConcurrentHashMap<>();

    public HeapPressureTracker(double warnThreshold, double blockThreshold, Duration warnDuration) {
        this.warnThreshold = warnThreshold;
        this.blockThreshold = blockThreshold;
        this.warnDuration = warnDuration == null ? Duration.ZERO : warnDuration;
    }

    public HeapPressureSnapshot update(String host, HeapSample sample, Instant now) {
        String key = host == null ? "" : host;
        HostState state = states.computeIfAbsent(key, ignored -> new HostState());
        synchronized (state) {
            state.updatedAt = now;
            if (sample == null || !sample.available()) {
                state.level = HeapPressureLevel.UNKNOWN;
                state.ratio = null;
                state.heapUsed = 0L;
                state.heapMax = 0L;
                state.warnSince = null;
                state.highSince = null;
                state.reason = sample == null ? "无采样结果" : sample.reason();
            } else {
                double ratio = sample.ratio();
                state.ratio = ratio;
                state.heapUsed = sample.heapUsed();
                state.heapMax = sample.heapMax();
                state.reason = null;
                if (ratio > blockThreshold) {
                    if (state.highSince == null) {
                        state.highSince = now;
                    }
                    if (state.warnSince == null) {
                        state.warnSince = now;
                    }
                    state.level = HeapPressureLevel.CRITICAL;
                } else if (ratio > warnThreshold) {
                    state.highSince = null;
                    if (state.warnSince == null) {
                        state.warnSince = now;
                    }
                    boolean sustained = warnDuration.isZero() || !now.isBefore(state.warnSince.plus(warnDuration));
                    state.level = sustained ? HeapPressureLevel.WARN : HeapPressureLevel.NORMAL;
                } else {
                    state.warnSince = null;
                    state.highSince = null;
                    state.level = HeapPressureLevel.NORMAL;
                }
            }
            return snapshot(key, state);
        }
    }

    public HeapPressureSnapshot unknown(String host, String reason, Instant now) {
        return update(host, HeapSample.unknown(reason), now);
    }

    public HeapPressureSnapshot current(String host) {
        String key = host == null ? "" : host;
        HostState state = states.get(key);
        if (state == null) {
            return HeapPressureSnapshot.unknown(key, "尚未采样", null);
        }
        synchronized (state) {
            return snapshot(key, state);
        }
    }

    /** 探针关闭或未知时按 UNKNOWN 处理，允许只读派发。 */
    public boolean allowReadDispatch(String host) {
        HostState state = states.get(host == null ? "" : host);
        if (state == null) {
            return true;
        }
        synchronized (state) {
            return state.level != HeapPressureLevel.CRITICAL;
        }
    }

    /** 清空所有主机的压力状态（用于运行期重置/测试隔离）。 */
    public void reset() {
        states.clear();
    }

    public List<HeapPressureSnapshot> snapshots() {
        List<HeapPressureSnapshot> result = new ArrayList<>();
        for (Map.Entry<String, HostState> entry : states.entrySet()) {
            HostState state = entry.getValue();
            synchronized (state) {
                result.add(snapshot(entry.getKey(), state));
            }
        }
        result.sort(Comparator.comparing(HeapPressureSnapshot::host));
        return result;
    }

    private HeapPressureSnapshot snapshot(String host, HostState state) {
        boolean blocked = state.level == HeapPressureLevel.CRITICAL;
        return new HeapPressureSnapshot(host, state.level, state.ratio, state.heapUsed, state.heapMax,
                blocked, state.updatedAt, state.reason);
    }

    private static final class HostState {
        private HeapPressureLevel level = HeapPressureLevel.UNKNOWN;
        private Double ratio;
        private long heapUsed;
        private long heapMax;
        private Instant warnSince;
        private Instant highSince;
        private Instant updatedAt;
        private String reason = "尚未采样";
    }
}
