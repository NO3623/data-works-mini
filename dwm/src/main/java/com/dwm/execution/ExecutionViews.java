package com.dwm.execution;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class ExecutionViews {

    private ExecutionViews() {
    }

    public record TaskView(
            Long id,
            Long teamId,
            Long repositoryId,
            Long connectionId,
            String taskType,
            String status,
            Long queueSeq,
            int attempt,
            Instant nextAttemptAt,
            String waitReason,
            Instant waitSince,
            List<String> lockKeys,
            Long dagRunId,
            Long dagNodeId,
            Instant startedAt,
            Instant finishedAt,
            String errorCode,
            String errorMessage,
            String sourceKey,
            String parserMode,
            String parserNote,
            Instant createdAt) {
    }

    public record ResultView(
            Long taskId,
            List<String> columns,
            List<Map<String, Object>> rows,
            int rowCount,
            boolean truncated,
            boolean previewTruncated,
            int rowLimit,
            long byteLimit) {
    }

    public record QueueView(
            int queued,
            int running,
            Map<String, Integer> byStatus,
            Map<String, Integer> waitReasons,
            Map<Long, Integer> queuedByTeam) {
    }

    /** 监控聚合用的只读统计快照；teamId 非空时各维度仅包含该团队。 */
    public record StatsView(
            Map<String, Integer> byStatus,
            Map<String, Integer> runningByType,
            Map<String, Integer> waitReasons,
            Map<Long, Integer> queuedByTeam,
            Map<Long, Integer> runningByTeam) {
    }
}
