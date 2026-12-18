package com.dwm.monitor;

import com.dwm.common.ClockProvider;
import com.dwm.config.DwmProperties;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.execution.ExecutionTask;
import com.dwm.execution.ReadDispatchGuard;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * HS2 堆压力服务：定时采样每个启用的 HS2 主机并驱动 {@link HeapPressureTracker}；
 * 同时作为 execution 的 {@link ReadDispatchGuard} 实现接入 DispatchScheduler 派发判定
 * （monitor 依赖 execution，execution 不反向依赖 monitor）。
 */
@Service
public class HeapPressureService implements ReadDispatchGuard {

    private final ClusterConnectionMapper connectionMapper;
    private final Hs2HeapProbe heapProbe;
    private final DwmProperties properties;
    private final ClockProvider clockProvider;
    private final HeapPressureTracker tracker;

    public HeapPressureService(ClusterConnectionMapper connectionMapper,
                               Hs2HeapProbe heapProbe,
                               DwmProperties properties,
                               ClockProvider clockProvider) {
        this.connectionMapper = connectionMapper;
        this.heapProbe = heapProbe;
        this.properties = properties;
        this.clockProvider = clockProvider;
        DwmProperties.HeapProperties heap = properties.getMonitor().getHeap();
        this.tracker = new HeapPressureTracker(heap.getWarnThreshold(), heap.getBlockThreshold(),
                Duration.ofSeconds(heap.getWarnDurationSec()));
    }

    /** 对所有启用连接对应的 HS2 主机采样一次（同一主机多个连接只采样一次）。 */
    public List<HeapPressureSnapshot> pollAll() {
        DwmProperties.HeapProperties heap = properties.getMonitor().getHeap();
        if (!heap.isEnabled()) {
            return tracker.snapshots();
        }
        Map<String, ClusterConnection> byHost = new LinkedHashMap<>();
        for (ClusterConnection connection : connectionMapper.findAll()) {
            if (!connection.isEnabled()) {
                continue;
            }
            String host = hostOf(connection.getClusterRef());
            if (host != null) {
                byHost.putIfAbsent(host, connection);
            }
        }
        List<HeapPressureSnapshot> snapshots = new ArrayList<>();
        for (Map.Entry<String, ClusterConnection> entry : byHost.entrySet()) {
            HeapSample sample;
            try {
                sample = heapProbe.sample(entry.getValue());
            } catch (RuntimeException ex) {
                sample = HeapSample.unknown("HS2 堆探针异常");
            }
            if (sample == null) {
                sample = HeapSample.unknown("HS2 堆探针无结果");
            }
            snapshots.add(tracker.update(entry.getKey(), sample, clockProvider.now()));
        }
        snapshots.sort(java.util.Comparator.comparing(HeapPressureSnapshot::host));
        return snapshots;
    }

    /** 返回所有已知主机（含已采样与启用连接推导出的未采样主机）的当前压力。 */
    public List<HeapPressureSnapshot> snapshots() {
        Map<String, HeapPressureSnapshot> result = new LinkedHashMap<>();
        for (ClusterConnection connection : connectionMapper.findAll()) {
            if (!connection.isEnabled()) {
                continue;
            }
            String host = hostOf(connection.getClusterRef());
            if (host != null) {
                result.put(host, tracker.current(host));
            }
        }
        for (HeapPressureSnapshot snapshot : tracker.snapshots()) {
            result.putIfAbsent(snapshot.host(), snapshot);
        }
        List<HeapPressureSnapshot> values = new ArrayList<>(result.values());
        values.sort(java.util.Comparator.comparing(HeapPressureSnapshot::host));
        return values;
    }

    /** 清空所有主机的堆压力状态（用于运行期重置/测试隔离），恢复后默认允许只读派发。 */
    public void reset() {
        tracker.reset();
    }

    public boolean isEnabled() {
        return properties.getMonitor().getHeap().isEnabled();
    }

    @Override
    public boolean allowReadDispatch(ExecutionTask task) {
        if (!isEnabled()) {
            return true;
        }
        if (task == null || task.getConnectionId() == null) {
            return true;
        }
        ClusterConnection connection = connectionMapper.findById(task.getConnectionId());
        if (connection == null) {
            return true;
        }
        String host = hostOf(connection.getClusterRef());
        if (host == null) {
            return true;
        }
        return tracker.allowReadDispatch(host);
    }

    /** 从 clusterRef（host:port）提取主机；无法解析返回 null。 */
    public static String hostOf(String clusterRef) {
        if (clusterRef == null || clusterRef.isBlank()) {
            return null;
        }
        String value = clusterRef.trim().toLowerCase(Locale.ROOT);
        int colon = value.lastIndexOf(':');
        if (colon > 0) {
            String portPart = value.substring(colon + 1);
            if (portPart.chars().allMatch(Character::isDigit)) {
                return value.substring(0, colon);
            }
        }
        return value;
    }
}
