package com.dwm.dag;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DagRunPlannerTest {

    private static final List<DagRunPlanner.NodeSpec> AB_C = List.of(
            new DagRunPlanner.NodeSpec(1L, 0, 1),
            new DagRunPlanner.NodeSpec(2L, 0, 2),
            new DagRunPlanner.NodeSpec(3L, 0, 3));

    private static final List<DagRunPlanner.EdgeSpec> A_TO_B = List.of(
            new DagRunPlanner.EdgeSpec(1L, 2L));

    private static Map<Long, DagNodeStatus> statuses(Object... pairs) {
        Map<Long, DagNodeStatus> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((Long) pairs[i], (DagNodeStatus) pairs[i + 1]);
        }
        return map;
    }

    @Test
    void readyNodesAreOrderedByPriorityThenTopoSeqThenNodeId() {
        List<DagRunPlanner.NodeSpec> specs = List.of(
                new DagRunPlanner.NodeSpec(1L, 0, 2),
                new DagRunPlanner.NodeSpec(2L, 0, 2),
                new DagRunPlanner.NodeSpec(3L, 1, 1),
                new DagRunPlanner.NodeSpec(4L, 0, 1));
        Map<Long, DagNodeStatus> all = new LinkedHashMap<>();
        for (DagRunPlanner.NodeSpec spec : specs) {
            all.put(spec.nodeId(), DagNodeStatus.PENDING);
        }

        DagRunPlanner.Plan plan = DagRunPlanner.plan(DagFailurePolicy.STOP_ON_FAILURE, specs, List.of(),
                all, Map.of(), DagRunStatus.QUEUED);

        assertThat(plan.readyNodeIds()).containsExactly(4L, 1L, 2L, 3L);
        assertThat(plan.nextRunStatus()).isEqualTo(DagRunStatus.RUNNING);
    }

    @Test
    void stopOnFailureSkipsPendingCancelsQueuedAndLetsRunningFinish() {
        DagRunPlanner.Plan pendingPlan = DagRunPlanner.plan(DagFailurePolicy.STOP_ON_FAILURE, AB_C, A_TO_B,
                statuses(1L, DagNodeStatus.FAILED, 2L, DagNodeStatus.PENDING, 3L, DagNodeStatus.PENDING),
                Map.of(), DagRunStatus.RUNNING);
        assertThat(pendingPlan.transitions().get(2L).status()).isEqualTo(DagNodeStatus.SKIPPED);
        assertThat(pendingPlan.transitions().get(2L).skipReason()).isEqualTo(DagRunPlanner.SKIP_DAG_STOPPED);
        assertThat(pendingPlan.transitions().get(3L).status()).isEqualTo(DagNodeStatus.SKIPPED);
        assertThat(pendingPlan.readyNodeIds()).isEmpty();
        assertThat(pendingPlan.nextRunStatus()).isEqualTo(DagRunStatus.FAILED);

        DagRunPlanner.Plan queuedPlan = DagRunPlanner.plan(DagFailurePolicy.STOP_ON_FAILURE, AB_C, A_TO_B,
                statuses(1L, DagNodeStatus.FAILED, 2L, DagNodeStatus.PENDING, 3L, DagNodeStatus.QUEUED),
                Map.of(), DagRunStatus.RUNNING);
        assertThat(queuedPlan.transitions().get(3L).status()).isEqualTo(DagNodeStatus.CANCELLED);
        assertThat(queuedPlan.nextRunStatus()).isEqualTo(DagRunStatus.FAILED);

        DagRunPlanner.Plan runningPlan = DagRunPlanner.plan(DagFailurePolicy.STOP_ON_FAILURE, AB_C, A_TO_B,
                statuses(1L, DagNodeStatus.FAILED, 2L, DagNodeStatus.PENDING, 3L, DagNodeStatus.RUNNING),
                Map.of(), DagRunStatus.RUNNING);
        assertThat(runningPlan.transitions()).containsOnlyKeys(2L);
        assertThat(runningPlan.nextRunStatus()).isEqualTo(DagRunStatus.RUNNING);
    }

    @Test
    void continueOnFailureSkipsFailedDownstreamAndKeepsOtherBranchesRunning() {
        DagRunPlanner.Plan running = DagRunPlanner.plan(DagFailurePolicy.CONTINUE_ON_FAILURE, AB_C, A_TO_B,
                statuses(1L, DagNodeStatus.FAILED, 2L, DagNodeStatus.PENDING, 3L, DagNodeStatus.PENDING),
                Map.of(), DagRunStatus.RUNNING);
        assertThat(running.transitions().get(2L).status()).isEqualTo(DagNodeStatus.SKIPPED);
        assertThat(running.transitions().get(2L).skipReason()).isEqualTo(DagRunPlanner.SKIP_UPSTREAM_FAILED);
        assertThat(running.transitions()).doesNotContainKey(3L);
        assertThat(running.readyNodeIds()).containsExactly(3L);
        assertThat(running.nextRunStatus()).isEqualTo(DagRunStatus.RUNNING);

        DagRunPlanner.Plan partial = DagRunPlanner.plan(DagFailurePolicy.CONTINUE_ON_FAILURE, AB_C, A_TO_B,
                statuses(1L, DagNodeStatus.FAILED, 2L, DagNodeStatus.SKIPPED, 3L, DagNodeStatus.SUCCESS),
                Map.of(2L, DagRunPlanner.SKIP_UPSTREAM_FAILED), DagRunStatus.RUNNING);
        assertThat(partial.readyNodeIds()).isEmpty();
        assertThat(partial.nextRunStatus()).isEqualTo(DagRunStatus.PARTIAL_SUCCESS);
    }

    @Test
    void pauseOnFailureBlocksDownstreamThenPausesWhenNothingRunnable() {
        DagRunPlanner.Plan running = DagRunPlanner.plan(DagFailurePolicy.PAUSE_ON_FAILURE, AB_C, A_TO_B,
                statuses(1L, DagNodeStatus.FAILED, 2L, DagNodeStatus.PENDING, 3L, DagNodeStatus.PENDING),
                Map.of(), DagRunStatus.RUNNING);
        assertThat(running.transitions().get(2L).status()).isEqualTo(DagNodeStatus.BLOCKED);
        assertThat(running.readyNodeIds()).containsExactly(3L);
        assertThat(running.nextRunStatus()).isEqualTo(DagRunStatus.RUNNING);

        DagRunPlanner.Plan paused = DagRunPlanner.plan(DagFailurePolicy.PAUSE_ON_FAILURE, AB_C, A_TO_B,
                statuses(1L, DagNodeStatus.FAILED, 2L, DagNodeStatus.BLOCKED, 3L, DagNodeStatus.SUCCESS),
                Map.of(), DagRunStatus.RUNNING);
        assertThat(paused.transitions()).isEmpty();
        assertThat(paused.readyNodeIds()).isEmpty();
        assertThat(paused.nextRunStatus()).isEqualTo(DagRunStatus.PAUSED);

        // retry 后节点与下游复位为 PENDING，重新出现就绪节点
        DagRunPlanner.Plan resumed = DagRunPlanner.plan(DagFailurePolicy.PAUSE_ON_FAILURE, AB_C, A_TO_B,
                statuses(1L, DagNodeStatus.PENDING, 2L, DagNodeStatus.PENDING, 3L, DagNodeStatus.SUCCESS),
                Map.of(), DagRunStatus.PAUSED);
        assertThat(resumed.readyNodeIds()).containsExactly(1L);
        assertThat(resumed.nextRunStatus()).isEqualTo(DagRunStatus.RUNNING);

        // skip 后无失败节点，聚合为 SUCCESS
        DagRunPlanner.Plan skipped = DagRunPlanner.plan(DagFailurePolicy.PAUSE_ON_FAILURE, AB_C, A_TO_B,
                statuses(1L, DagNodeStatus.SKIPPED, 2L, DagNodeStatus.SKIPPED, 3L, DagNodeStatus.SUCCESS),
                Map.of(1L, DagRunPlanner.SKIP_USER, 2L, DagRunPlanner.SKIP_UPSTREAM_SKIPPED),
                DagRunStatus.PAUSED);
        assertThat(skipped.readyNodeIds()).isEmpty();
        assertThat(skipped.nextRunStatus()).isEqualTo(DagRunStatus.SUCCESS);
    }

    @Test
    void rerunOutOfScopeSkippedNodesSatisfyDownstreamReadiness() {
        DagRunPlanner.Plan plan = DagRunPlanner.plan(DagFailurePolicy.STOP_ON_FAILURE, AB_C, A_TO_B,
                statuses(1L, DagNodeStatus.SKIPPED, 2L, DagNodeStatus.PENDING, 3L, DagNodeStatus.SKIPPED),
                Map.of(1L, DagRunPlanner.SKIP_NOT_IN_RERUN_SCOPE, 3L, DagRunPlanner.SKIP_NOT_IN_RERUN_SCOPE),
                DagRunStatus.QUEUED);
        assertThat(plan.readyNodeIds()).containsExactly(2L);
        assertThat(plan.nextRunStatus()).isEqualTo(DagRunStatus.RUNNING);
    }
}
