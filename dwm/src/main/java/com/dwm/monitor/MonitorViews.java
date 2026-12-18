package com.dwm.monitor;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class MonitorViews {

    private MonitorViews() {
    }

    public record ProbeView(Long connectionId,
                            Long teamId,
                            String connectionName,
                            String status,
                            long latencyMs,
                            String errorSummary,
                            Instant checkedAt) {
    }

    public record HeapPressureView(String host,
                                   String level,
                                   Double ratio,
                                   long heapUsed,
                                   long heapMax,
                                   boolean blocksReadDispatch,
                                   Instant updatedAt,
                                   String reason) {
    }

    public record AlertView(String type, String severity, String message, Map<String, Object> detail) {
    }

    public record StuckRunView(Long runId, Long dagId, String status, long ageSeconds) {
    }

    public record OverviewView(Instant generatedAt,
                               Long teamId,
                               Map<String, Integer> tasksByStatus,
                               int activeTotal,
                               Map<String, Integer> activeByType,
                               int queueDepth,
                               Map<Long, Integer> queuedByTeam,
                               Map<Long, Integer> activeByTeam,
                               Map<String, Integer> waitReasons,
                               long retryTotal,
                               long lockExpiredTotal,
                               long dagStuckSeconds,
                               List<StuckRunView> dagStuckRuns,
                               long crossTeamAccessDenied,
                               List<AlertView> alerts,
                               List<HeapPressureView> heapPressure) {
    }
}
