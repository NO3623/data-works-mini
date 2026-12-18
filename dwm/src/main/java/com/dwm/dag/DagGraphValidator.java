package com.dwm.dag;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;

/** 校验结果：拓扑序（1 起）与深度（最长依赖链节点数）。 */
public final class DagGraphValidator {

    public static final int TOPO_SEQ_START = 1;

    private DagGraphValidator() {
    }

    public record NodeRef(Long id, String name) {
    }

    public record EdgeRef(Long from, Long to) {
    }

    public record Result(Map<Long, Integer> topoSeq, java.util.List<Long> topoOrder,
                         Map<Long, Integer> depth, int maxDepth) {
    }

    public static final class DagValidationException extends RuntimeException {
        private final String reason;
        private final java.util.List<Long> cyclePath;
        private final Map<String, Object> detail;

        public DagValidationException(String reason, String message, java.util.List<Long> cyclePath,
                                      Map<String, Object> detail) {
            super(message);
            this.reason = reason;
            this.cyclePath = cyclePath == null ? java.util.List.of() : java.util.List.copyOf(cyclePath);
            this.detail = detail == null ? Map.of() : detail;
        }

        public String getReason() {
            return reason;
        }

        public java.util.List<Long> getCyclePath() {
            return cyclePath;
        }

        public Map<String, Object> getDetail() {
            return detail;
        }
    }

    /**
     * 校验节点数、重复边、自环、环（返回环路径）、深度上限，并计算 topo_seq。
     * topo_seq 从 1 开始；同层按节点输入顺序确定，保证结果稳定。
     */
    public static Result validate(java.util.List<NodeRef> nodes, java.util.List<EdgeRef> edges,
                                  int maxNodes, int maxDepthLimit) {
        if (nodes == null || nodes.isEmpty()) {
            throw new DagValidationException("EMPTY", "DAG 至少需要一个节点",
                    null, Map.of("minNodes", 1));
        }
        if (nodes.size() > maxNodes) {
            throw new DagValidationException("TOO_MANY_NODES", "节点数超过上限 " + maxNodes,
                    null, Map.of("maxNodes", maxNodes, "nodeCount", nodes.size()));
        }
        Map<Long, NodeRef> nodeById = new LinkedHashMap<>();
        Map<String, Long> idByName = new LinkedHashMap<>();
        for (NodeRef node : nodes) {
            if (node.id() == null || nodeById.put(node.id(), node) != null) {
                throw new DagValidationException("DUPLICATE_NODE_ID", "节点标识重复", null, Map.of());
            }
            if (node.name() == null || node.name().isBlank()) {
                throw new DagValidationException("INVALID_NODE_NAME", "节点名称不能为空", null, Map.of());
            }
            if (idByName.put(node.name(), node.id()) != null) {
                throw new DagValidationException("DUPLICATE_NODE_NAME", "节点名称重复: " + node.name(),
                        null, Map.of("nodeName", node.name()));
            }
        }

        Map<Long, Integer> indegree = new LinkedHashMap<>();
        Map<Long, java.util.List<Long>> adjacency = new LinkedHashMap<>();
        Map<Long, java.util.List<Long>> reverse = new LinkedHashMap<>();
        for (Long id : nodeById.keySet()) {
            indegree.put(id, 0);
            adjacency.put(id, new java.util.ArrayList<>());
            reverse.put(id, new java.util.ArrayList<>());
        }
        java.util.Set<String> seenEdges = new java.util.HashSet<>();
        if (edges != null) {
            for (EdgeRef edge : edges) {
                if (edge == null || edge.from() == null || edge.to() == null
                        || !nodeById.containsKey(edge.from()) || !nodeById.containsKey(edge.to())) {
                    throw new DagValidationException("UNKNOWN_EDGE_NODE", "边引用了不存在的节点",
                            null, Map.of());
                }
                if (edge.from().equals(edge.to())) {
                    throw new DagValidationException("CYCLE", "DAG 不允许自环", java.util.List.of(edge.from(), edge.to()),
                            Map.of("cyclePath", java.util.List.of(edge.from(), edge.to())));
                }
                String key = edge.from() + "->" + edge.to();
                if (!seenEdges.add(key)) {
                    throw new DagValidationException("DUPLICATE_EDGE", "存在重复边",
                            null, Map.of("fromNodeId", edge.from(), "toNodeId", edge.to()));
                }
                adjacency.get(edge.from()).add(edge.to());
                reverse.get(edge.to()).add(edge.from());
                indegree.merge(edge.to(), 1, Integer::sum);
            }
        }

        // Kahn 拓扑排序，零入度节点按输入顺序处理。
        java.util.ArrayDeque<Long> queue = new java.util.ArrayDeque<>();
        for (NodeRef node : nodes) {
            if (indegree.get(node.id()) == 0) {
                queue.addLast(node.id());
            }
        }
        java.util.List<Long> topoOrder = new java.util.ArrayList<>();
        Map<Long, Integer> indegreeWork = new LinkedHashMap<>(indegree);
        while (!queue.isEmpty()) {
            Long id = queue.pollFirst();
            topoOrder.add(id);
            for (Long next : adjacency.get(id)) {
                int remaining = indegreeWork.merge(next, -1, Integer::sum);
                if (remaining == 0) {
                    queue.addLast(next);
                }
            }
        }
        if (topoOrder.size() != nodes.size()) {
            java.util.List<Long> cyclePath = findCyclePath(nodes, adjacency, topoOrder);
            throw new DagValidationException("CYCLE", "DAG 存在环", cyclePath,
                    Map.of("cyclePath", cyclePath));
        }

        Map<Long, Integer> topoSeq = new LinkedHashMap<>();
        for (int i = 0; i < topoOrder.size(); i++) {
            topoSeq.put(topoOrder.get(i), i + TOPO_SEQ_START);
        }
        Map<Long, Integer> depth = new LinkedHashMap<>();
        int maxDepth = 0;
        for (Long id : topoOrder) {
            int nodeDepth = 1;
            for (Long up : reverse.get(id)) {
                nodeDepth = Math.max(nodeDepth, depth.get(up) + 1);
            }
            depth.put(id, nodeDepth);
            maxDepth = Math.max(maxDepth, nodeDepth);
        }
        if (maxDepth > maxDepthLimit) {
            throw new DagValidationException("TOO_DEEP", "依赖链深度超过上限 " + maxDepthLimit,
                    null, Map.of("maxDepth", maxDepthLimit, "depth", maxDepth));
        }
        return new Result(topoSeq, topoOrder, depth, maxDepth);
    }

    /** 在未进入拓扑序的节点（即环上节点）中 DFS 找出闭合环路径，首尾相同。 */
    private static java.util.List<Long> findCyclePath(java.util.List<NodeRef> nodes,
                                                      Map<Long, java.util.List<Long>> adjacency,
                                                      java.util.List<Long> topoOrder) {
        java.util.Set<Long> ordered = new java.util.LinkedHashSet<>(topoOrder);
        java.util.List<Long> remaining = new java.util.ArrayList<>();
        for (NodeRef node : nodes) {
            if (!ordered.contains(node.id())) {
                remaining.add(node.id());
            }
        }
        java.util.Set<Long> remainingSet = new java.util.LinkedHashSet<>(remaining);
        Map<Long, Integer> state = new java.util.HashMap<>();
        java.util.List<Long> stack = new java.util.ArrayList<>();
        for (Long start : remaining) {
            if (state.getOrDefault(start, 0) != 0) {
                continue;
            }
            java.util.List<Long> cycle = dfs(start, adjacency, remainingSet, state, stack);
            if (cycle != null) {
                return cycle;
            }
        }
        return java.util.List.of();
    }

    private static java.util.List<Long> dfs(Long current, Map<Long, java.util.List<Long>> adjacency,
                                            java.util.Set<Long> allowed, Map<Long, Integer> state,
                                            java.util.List<Long> stack) {
        state.put(current, 1);
        stack.add(current);
        for (Long next : adjacency.getOrDefault(current, java.util.List.of())) {
            if (!allowed.contains(next)) {
                continue;
            }
            int nextState = state.getOrDefault(next, 0);
            if (nextState == 0) {
                java.util.List<Long> cycle = dfs(next, adjacency, allowed, state, stack);
                if (cycle != null) {
                    return cycle;
                }
            } else if (nextState == 1) {
                int index = stack.indexOf(next);
                java.util.List<Long> cycle = new java.util.ArrayList<>(stack.subList(index, stack.size()));
                cycle.add(next);
                return cycle;
            }
        }
        stack.remove(stack.size() - 1);
        state.put(current, 2);
        return null;
    }
}
