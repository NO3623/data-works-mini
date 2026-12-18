package com.dwm.dag;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 重跑范围计算：FAILED_AND_DOWNSTREAM（默认）/ FULL / MANUAL。 */
public final class DagRerunScope {

    private DagRerunScope() {
    }

    public static Set<Long> resolve(RerunMode mode,
                                    DagRunStatus originalRunStatus,
                                    Map<Long, DagNodeStatus> originalStatuses,
                                    List<DagRunPlanner.EdgeSpec> edges,
                                    List<Long> manualNodeIds,
                                    Collection<Long> allNodeIds) {
        RerunMode effective = mode == null ? RerunMode.FAILED_AND_DOWNSTREAM : mode;
        if (originalRunStatus == DagRunStatus.SUCCESS && effective != RerunMode.FULL) {
            throw new DwmException(ErrorCode.RERUN_MODE_NOT_ALLOWED, "对 SUCCESS 运行只允许 FULL 重跑");
        }
        Set<Long> all = new LinkedHashSet<>(allNodeIds);
        if (effective == RerunMode.FULL) {
            return all;
        }
        if (effective == RerunMode.MANUAL) {
            if (manualNodeIds == null || manualNodeIds.isEmpty()) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "MANUAL 重跑必须提供 nodeIds");
            }
            Set<Long> selected = new LinkedHashSet<>();
            for (Long nodeId : manualNodeIds) {
                if (nodeId == null || !all.contains(nodeId)) {
                    throw new DwmException(ErrorCode.NOT_DAG_NODE, "节点不属于该 DAG",
                            Map.of("nodeId", String.valueOf(nodeId)));
                }
                selected.add(nodeId);
            }
            Set<Long> scope = new LinkedHashSet<>(selected);
            scope.addAll(DagRunPlanner.downstreamClosure(selected, edges));
            return scope;
        }
        // FAILED_AND_DOWNSTREAM: 失败/中断/取消节点及其全部下游。
        Set<Long> seeds = new LinkedHashSet<>();
        for (Map.Entry<Long, DagNodeStatus> entry : originalStatuses.entrySet()) {
            DagNodeStatus status = entry.getValue();
            if (status == DagNodeStatus.FAILED || status == DagNodeStatus.INTERRUPTED
                    || status == DagNodeStatus.CANCELLED) {
                seeds.add(entry.getKey());
            }
        }
        Set<Long> scope = new LinkedHashSet<>(seeds);
        scope.addAll(DagRunPlanner.downstreamClosure(seeds, edges));
        return scope;
    }
}
