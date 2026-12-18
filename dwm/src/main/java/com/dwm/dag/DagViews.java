package com.dwm.dag;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class DagViews {

    private DagViews() {
    }

    public record NodeView(
            Long id,
            String name,
            String nodeType,
            Long scriptId,
            Integer scriptVersion,
            String sqlText,
            Map<String, Object> params,
            int priority,
            int topoSeq,
            int orderIndex,
            Long connectionId) {
    }

    public record EdgeView(
            Long id,
            Long fromNodeId,
            Long toNodeId,
            String from,
            String to) {
    }

    public record DagView(
            Long id,
            Long teamId,
            Long repositoryId,
            String name,
            int version,
            boolean enabled,
            String failurePolicy,
            Integer timeoutSec,
            int maxParallel,
            Instant deletedAt,
            Instant createdAt,
            Instant updatedAt,
            List<NodeView> nodes,
            List<EdgeView> edges) {
    }

    public record RunView(
            Long id,
            Long dagId,
            int dagVersion,
            Long teamId,
            Long repositoryId,
            String status,
            String failurePolicy,
            Map<String, Object> params,
            Long triggeredBy,
            Long rerunOf,
            String rerunMode,
            Instant startedAt,
            Instant finishedAt,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record RunNodeView(
            Long nodeId,
            String name,
            String status,
            int attempt,
            Long taskId,
            int priority,
            int topoSeq,
            Instant queuedAt,
            Instant startedAt,
            Instant finishedAt,
            String error,
            String skipReason) {
    }

    public record RunDetailView(
            RunView run,
            List<RunNodeView> nodes,
            List<EdgeView> edges) {
    }

    public record GraphNodeView(
            Long nodeId,
            String name,
            String nodeType,
            Long scriptId,
            Integer scriptVersion,
            String sqlText,
            Long connectionId,
            int priority,
            int topoSeq,
            int orderIndex,
            String status,
            int attempt,
            Long taskId,
            Instant queuedAt,
            Instant startedAt,
            Instant finishedAt,
            String error,
            String skipReason) {
    }

    public record GraphEdgeView(
            Long fromNodeId,
            Long toNodeId,
            String from,
            String to) {
    }

    public record GraphView(
            RunView run,
            List<GraphNodeView> nodes,
            List<GraphEdgeView> edges,
            Object layout) {
    }

    public record TimelineEntry(
            Long nodeId,
            String name,
            String status,
            int attempt,
            Long taskId,
            int topoSeq,
            Instant queuedAt,
            Instant startedAt,
            Instant finishedAt,
            String error,
            String skipReason) {
    }

    public record TimelineView(
            Long runId,
            String status,
            Instant startedAt,
            Instant finishedAt,
            List<TimelineEntry> entries) {
    }
}
