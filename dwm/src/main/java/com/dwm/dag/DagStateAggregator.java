package com.dwm.dag;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** 终态聚合：FAILED > CANCELLED > INTERRUPTED > PARTIAL_SUCCESS > SUCCESS。 */
public final class DagStateAggregator {

    private DagStateAggregator() {
    }

    /**
     * 根据节点终态集合与失败策略计算运行终态候选并取最高优先级。
     * STOP_ON_FAILURE 下失败即 FAILED；CONTINUE_ON_FAILURE 下同时存在成功与失败为 PARTIAL_SUCCESS。
     * 全部节点为 SUCCESS/SKIPPED 时返回 SUCCESS。
     */
    public static DagRunStatus aggregateTerminal(DagFailurePolicy policy, Collection<DagNodeStatus> statuses) {
        DagFailurePolicy effectivePolicy = policy == null ? DagFailurePolicy.STOP_ON_FAILURE : policy;
        boolean hasFailed = statuses.contains(DagNodeStatus.FAILED);
        boolean hasSuccess = statuses.contains(DagNodeStatus.SUCCESS);
        boolean hasCancelled = statuses.contains(DagNodeStatus.CANCELLED);
        boolean hasInterrupted = statuses.contains(DagNodeStatus.INTERRUPTED);

        List<DagRunStatus> candidates = new ArrayList<>();
        if (hasFailed) {
            candidates.add(effectivePolicy == DagFailurePolicy.CONTINUE_ON_FAILURE && hasSuccess
                    ? DagRunStatus.PARTIAL_SUCCESS : DagRunStatus.FAILED);
        }
        if (hasCancelled) {
            candidates.add(DagRunStatus.CANCELLED);
        }
        if (hasInterrupted) {
            candidates.add(DagRunStatus.INTERRUPTED);
        }
        if (hasSuccess) {
            candidates.add(DagRunStatus.SUCCESS);
        }
        if (candidates.isEmpty()) {
            return DagRunStatus.SUCCESS;
        }
        return candidates.stream()
                .min((left, right) -> Integer.compare(left.terminalPriority(), right.terminalPriority()))
                .orElse(DagRunStatus.SUCCESS);
    }
}
