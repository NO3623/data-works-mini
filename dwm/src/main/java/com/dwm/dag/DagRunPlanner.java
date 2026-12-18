package com.dwm.dag;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 纯逻辑状态推演：根据当前节点状态与失败策略计算节点状态迁移、就绪节点与运行状态。
 * 不访问数据库，便于单元测试三种失败策略与入队排序。
 */
public final class DagRunPlanner {

    public static final String SKIP_NOT_IN_RERUN_SCOPE = "NOT_IN_RERUN_SCOPE";
    public static final String SKIP_DAG_STOPPED = "DAG_STOPPED_ON_FAILURE";
    public static final String SKIP_UPSTREAM_FAILED = "UPSTREAM_FAILED";
    public static final String SKIP_UPSTREAM_SKIPPED = "UPSTREAM_SKIPPED";
    public static final String SKIP_UPSTREAM_INTERRUPTED = "UPSTREAM_INTERRUPTED";
    public static final String SKIP_UPSTREAM_CANCELLED = "UPSTREAM_CANCELLED";
    public static final String SKIP_RUN_CANCELLED = "RUN_CANCELLED";
    public static final String SKIP_USER = "USER_SKIPPED";

    private DagRunPlanner() {
    }

    public record NodeSpec(Long nodeId, int priority, int topoSeq) {
    }

    public record EdgeSpec(Long fromNodeId, Long toNodeId) {
    }

    public record NodeTransition(DagNodeStatus status, String skipReason) {
    }

    public record Plan(Map<Long, NodeTransition> transitions,
                       List<Long> readyNodeIds,
                       DagRunStatus nextRunStatus) {
    }

    public static Plan plan(DagFailurePolicy policy,
                            List<NodeSpec> nodes,
                            List<EdgeSpec> edges,
                            Map<Long, DagNodeStatus> statuses,
                            Map<Long, String> skipReasons,
                            DagRunStatus currentRunStatus) {
        DagFailurePolicy effectivePolicy = policy == null ? DagFailurePolicy.STOP_ON_FAILURE : policy;
        Map<Long, NodeSpec> specById = new LinkedHashMap<>();
        for (NodeSpec spec : nodes) {
            specById.put(spec.nodeId(), spec);
        }
        Map<Long, List<Long>> upstream = new LinkedHashMap<>();
        Map<Long, List<Long>> downstream = new LinkedHashMap<>();
        for (Long id : specById.keySet()) {
            upstream.put(id, new ArrayList<>());
            downstream.put(id, new ArrayList<>());
        }
        List<EdgeSpec> knownEdges = new ArrayList<>();
        if (edges != null) {
            for (EdgeSpec edge : edges) {
                if (edge.fromNodeId() == null || edge.toNodeId() == null) {
                    continue;
                }
                if (!specById.containsKey(edge.fromNodeId()) || !specById.containsKey(edge.toNodeId())) {
                    continue;
                }
                knownEdges.add(edge);
                upstream.get(edge.toNodeId()).add(edge.fromNodeId());
                downstream.get(edge.fromNodeId()).add(edge.toNodeId());
            }
        }

        Map<Long, DagNodeStatus> effective = new LinkedHashMap<>();
        for (Long id : specById.keySet()) {
            effective.put(id, statuses.getOrDefault(id, DagNodeStatus.PENDING));
        }
        Map<Long, String> effectiveSkipReason = new HashMap<>();
        if (skipReasons != null) {
            effectiveSkipReason.putAll(skipReasons);
        }
        Map<Long, NodeTransition> transitions = new LinkedHashMap<>();

        Set<Long> failed = new LinkedHashSet<>();
        for (Map.Entry<Long, DagNodeStatus> entry : effective.entrySet()) {
            if (entry.getValue() == DagNodeStatus.FAILED) {
                failed.add(entry.getKey());
            }
        }

        if (!failed.isEmpty()) {
            Set<Long> failedDownstream = downstreamClosure(failed, knownEdges);
            failedDownstream.removeAll(failed);
            switch (effectivePolicy) {
                case STOP_ON_FAILURE -> {
                    for (Long id : specById.keySet()) {
                        DagNodeStatus status = effective.get(id);
                        if (status == DagNodeStatus.PENDING || status == DagNodeStatus.BLOCKED) {
                            transition(effective, effectiveSkipReason, transitions, id,
                                    DagNodeStatus.SKIPPED, SKIP_DAG_STOPPED);
                        } else if (status == DagNodeStatus.QUEUED) {
                            transition(effective, effectiveSkipReason, transitions, id,
                                    DagNodeStatus.CANCELLED, SKIP_DAG_STOPPED);
                        }
                    }
                }
                case CONTINUE_ON_FAILURE -> {
                    for (Long id : failedDownstream) {
                        DagNodeStatus status = effective.get(id);
                        if (status == DagNodeStatus.PENDING || status == DagNodeStatus.BLOCKED) {
                            transition(effective, effectiveSkipReason, transitions, id,
                                    DagNodeStatus.SKIPPED, SKIP_UPSTREAM_FAILED);
                        }
                    }
                }
                case PAUSE_ON_FAILURE -> {
                    for (Long id : failedDownstream) {
                        if (effective.get(id) == DagNodeStatus.PENDING) {
                            transition(effective, effectiveSkipReason, transitions, id,
                                    DagNodeStatus.BLOCKED, null);
                        }
                    }
                }
                default -> {
                }
            }
        }

        List<Long> ready = new ArrayList<>();
        for (NodeSpec spec : nodes) {
            if (effective.get(spec.nodeId()) != DagNodeStatus.PENDING) {
                continue;
            }
            boolean allUpstreamReady = true;
            for (Long up : upstream.get(spec.nodeId())) {
                DagNodeStatus upStatus = effective.get(up);
                String upReason = effectiveSkipReason.get(up);
                boolean satisfied = upStatus == DagNodeStatus.SUCCESS
                        || (upStatus == DagNodeStatus.SKIPPED && SKIP_NOT_IN_RERUN_SCOPE.equals(upReason));
                if (!satisfied) {
                    allUpstreamReady = false;
                    break;
                }
            }
            if (allUpstreamReady) {
                ready.add(spec.nodeId());
            }
        }
        ready.sort(Comparator
                .comparingInt((Long id) -> specById.get(id).priority())
                .thenComparingInt(id -> specById.get(id).topoSeq())
                .thenComparingLong(Long::longValue));

        boolean active = effective.values().stream()
                .anyMatch(status -> status == DagNodeStatus.RUNNING || status == DagNodeStatus.QUEUED);
        boolean pending = effective.values().stream().anyMatch(status -> status == DagNodeStatus.PENDING);
        boolean anyFailed = effective.values().stream().anyMatch(status -> status == DagNodeStatus.FAILED);
        DagRunStatus nextStatus;
        if (active || pending) {
            nextStatus = DagRunStatus.RUNNING;
        } else if (effectivePolicy == DagFailurePolicy.PAUSE_ON_FAILURE && anyFailed) {
            nextStatus = DagRunStatus.PAUSED;
        } else {
            nextStatus = DagStateAggregator.aggregateTerminal(effectivePolicy, effective.values());
        }
        return new Plan(transitions, ready, nextStatus);
    }

    private static void transition(Map<Long, DagNodeStatus> effective,
                                   Map<Long, String> skipReasons,
                                   Map<Long, NodeTransition> transitions,
                                   Long nodeId,
                                   DagNodeStatus status,
                                   String skipReason) {
        if (effective.get(nodeId) == status) {
            return;
        }
        effective.put(nodeId, status);
        if (skipReason == null) {
            skipReasons.remove(nodeId);
        } else {
            skipReasons.put(nodeId, skipReason);
        }
        transitions.put(nodeId, new NodeTransition(status, skipReason));
    }

    /** 返回 seeds 及其所有可达下游（含 seeds 自身）。 */
    public static Set<Long> downstreamClosure(Collection<Long> seeds, List<EdgeSpec> edges) {
        Map<Long, List<Long>> adjacency = new HashMap<>();
        if (edges != null) {
            for (EdgeSpec edge : edges) {
                if (edge.fromNodeId() != null && edge.toNodeId() != null) {
                    adjacency.computeIfAbsent(edge.fromNodeId(), ignored -> new ArrayList<>())
                            .add(edge.toNodeId());
                }
            }
        }
        Set<Long> visited = new LinkedHashSet<>();
        Deque<Long> queue = new ArrayDeque<>();
        for (Long seed : seeds) {
            if (seed != null && visited.add(seed)) {
                queue.addLast(seed);
            }
        }
        while (!queue.isEmpty()) {
            Long current = queue.pollFirst();
            for (Long next : adjacency.getOrDefault(current, List.of())) {
                if (visited.add(next)) {
                    queue.addLast(next);
                }
            }
        }
        return visited;
    }

    public static Set<Long> upstreamOf(Collection<Long> seeds, List<EdgeSpec> edges) {
        Map<Long, List<Long>> reverse = new HashMap<>();
        if (edges != null) {
            for (EdgeSpec edge : edges) {
                if (edge.fromNodeId() != null && edge.toNodeId() != null) {
                    reverse.computeIfAbsent(edge.toNodeId(), ignored -> new ArrayList<>())
                            .add(edge.fromNodeId());
                }
            }
        }
        Set<Long> visited = new HashSet<>();
        Deque<Long> queue = new ArrayDeque<>();
        for (Long seed : seeds) {
            if (seed != null && visited.add(seed)) {
                queue.addLast(seed);
            }
        }
        while (!queue.isEmpty()) {
            Long current = queue.pollFirst();
            for (Long previous : reverse.getOrDefault(current, List.of())) {
                if (visited.add(previous)) {
                    queue.addLast(previous);
                }
            }
        }
        return visited;
    }
}
