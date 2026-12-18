package com.dwm.dag;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DagRerunScopeTest {

    private static final List<DagRunPlanner.EdgeSpec> EDGES = List.of(
            new DagRunPlanner.EdgeSpec(1L, 2L),
            new DagRunPlanner.EdgeSpec(2L, 3L),
            new DagRunPlanner.EdgeSpec(2L, 4L));
    private static final List<Long> ALL = List.of(1L, 2L, 3L, 4L);

    private static Map<Long, DagNodeStatus> failedOriginal() {
        Map<Long, DagNodeStatus> statuses = new LinkedHashMap<>();
        statuses.put(1L, DagNodeStatus.SUCCESS);
        statuses.put(2L, DagNodeStatus.FAILED);
        statuses.put(3L, DagNodeStatus.SKIPPED);
        statuses.put(4L, DagNodeStatus.SUCCESS);
        return statuses;
    }

    @Test
    void failedAndDownstreamIsDefaultAndIncludesTransitiveDownstream() {
        Set<Long> scope = DagRerunScope.resolve(null, DagRunStatus.FAILED, failedOriginal(), EDGES, null, ALL);
        assertThat(scope).containsExactlyInAnyOrder(2L, 3L, 4L);
    }

    @Test
    void fullScopeCoversEveryNode() {
        Set<Long> scope = DagRerunScope.resolve(RerunMode.FULL, DagRunStatus.SUCCESS,
                Map.of(1L, DagNodeStatus.SUCCESS), EDGES, null, ALL);
        assertThat(scope).containsExactlyInAnyOrder(1L, 2L, 3L, 4L);
    }

    @Test
    void manualScopeIncludesSelectedNodesAndDownstream() {
        Set<Long> leafOnly = DagRerunScope.resolve(RerunMode.MANUAL, DagRunStatus.FAILED,
                failedOriginal(), EDGES, List.of(3L), ALL);
        assertThat(leafOnly).containsExactly(3L);

        Set<Long> root = DagRerunScope.resolve(RerunMode.MANUAL, DagRunStatus.FAILED,
                failedOriginal(), EDGES, List.of(1L), ALL);
        assertThat(root).containsExactlyInAnyOrder(1L, 2L, 3L, 4L);
    }

    @Test
    void manualNodeNotInDagReturnsNotDagNode() {
        assertThatThrownBy(() -> DagRerunScope.resolve(RerunMode.MANUAL, DagRunStatus.FAILED,
                failedOriginal(), EDGES, List.of(999L), ALL))
                .isInstanceOfSatisfying(DwmException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.NOT_DAG_NODE));
        assertThatThrownBy(() -> DagRerunScope.resolve(RerunMode.MANUAL, DagRunStatus.FAILED,
                failedOriginal(), EDGES, List.of(), ALL))
                .isInstanceOfSatisfying(DwmException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    @Test
    void successRunOnlyAllowsFullRerun() {
        assertThatThrownBy(() -> DagRerunScope.resolve(RerunMode.FAILED_AND_DOWNSTREAM, DagRunStatus.SUCCESS,
                Map.of(1L, DagNodeStatus.SUCCESS), EDGES, null, ALL))
                .isInstanceOfSatisfying(DwmException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.RERUN_MODE_NOT_ALLOWED));
        assertThatThrownBy(() -> DagRerunScope.resolve(RerunMode.MANUAL, DagRunStatus.SUCCESS,
                Map.of(1L, DagNodeStatus.SUCCESS), EDGES, List.of(1L), ALL))
                .isInstanceOfSatisfying(DwmException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.RERUN_MODE_NOT_ALLOWED));
        assertThat(DagRerunScope.resolve(RerunMode.FULL, DagRunStatus.SUCCESS,
                Map.of(1L, DagNodeStatus.SUCCESS), EDGES, null, ALL)).hasSize(4);
    }
}
