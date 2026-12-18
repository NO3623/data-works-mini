package com.dwm.dag;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

/** 触发运行时冻结的图快照，运行/重跑均基于该快照，不受后续定义修改影响。 */
public record DagSnapshot(
        Long dagId,
        String name,
        int version,
        String failurePolicy,
        Integer timeoutSec,
        int maxParallel,
        Object layout,
        List<SnapshotNode> nodes,
        List<SnapshotEdge> edges) {

    public record SnapshotNode(
            Long nodeId,
            String name,
            String nodeType,
            Long scriptId,
            Integer scriptVersion,
            Long scriptVersionId,
            String sqlText,
            Map<String, Object> params,
            int priority,
            int topoSeq,
            int orderIndex,
            Long connectionId) {
    }

    public record SnapshotEdge(Long fromNodeId, Long toNodeId) {
    }

    public DagFailurePolicy policy() {
        return DagFailurePolicy.parse(failurePolicy);
    }

    public SnapshotNode node(Long nodeId) {
        if (nodes == null) {
            return null;
        }
        for (SnapshotNode node : nodes) {
            if (node.nodeId() != null && node.nodeId().equals(nodeId)) {
                return node;
            }
        }
        return null;
    }

    public List<DagRunPlanner.EdgeSpec> edgeSpecs() {
        if (edges == null) {
            return List.of();
        }
        return edges.stream()
                .map(edge -> new DagRunPlanner.EdgeSpec(edge.fromNodeId(), edge.toNodeId()))
                .toList();
    }

    public static DagSnapshot parse(ObjectMapper objectMapper, String json) {
        try {
            return objectMapper.readValue(json, DagSnapshot.class);
        } catch (Exception ex) {
            throw new IllegalStateException("DAG 快照解析失败", ex);
        }
    }
}
