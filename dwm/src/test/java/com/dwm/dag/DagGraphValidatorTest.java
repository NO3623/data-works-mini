package com.dwm.dag;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DagGraphValidatorTest {

    private static List<DagGraphValidator.NodeRef> nodes(int count) {
        List<DagGraphValidator.NodeRef> nodes = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            nodes.add(new DagGraphValidator.NodeRef((long) i, "n" + i));
        }
        return nodes;
    }

    @Test
    void topoSortAssignsDeterministicSequenceAndDepth() {
        List<DagGraphValidator.NodeRef> nodes = List.of(
                new DagGraphValidator.NodeRef(1L, "a"),
                new DagGraphValidator.NodeRef(2L, "b"),
                new DagGraphValidator.NodeRef(3L, "c"),
                new DagGraphValidator.NodeRef(4L, "d"));
        List<DagGraphValidator.EdgeRef> edges = List.of(
                new DagGraphValidator.EdgeRef(1L, 2L),
                new DagGraphValidator.EdgeRef(2L, 3L),
                new DagGraphValidator.EdgeRef(1L, 4L));

        DagGraphValidator.Result result = DagGraphValidator.validate(nodes, edges, 50, 20);

        assertThat(result.topoSeq().get(1L)).isEqualTo(1);
        assertThat(result.topoSeq().get(2L)).isEqualTo(2);
        assertThat(result.topoSeq().get(4L)).isEqualTo(3);
        assertThat(result.topoSeq().get(3L)).isEqualTo(4);
        assertThat(result.depth().get(3L)).isEqualTo(3);
        assertThat(result.maxDepth()).isEqualTo(3);
    }

    @Test
    void cycleDetectionReturnsClosedCyclePath() {
        List<DagGraphValidator.NodeRef> nodes = List.of(
                new DagGraphValidator.NodeRef(1L, "a"),
                new DagGraphValidator.NodeRef(2L, "b"),
                new DagGraphValidator.NodeRef(3L, "c"));
        List<DagGraphValidator.EdgeRef> edges = List.of(
                new DagGraphValidator.EdgeRef(1L, 2L),
                new DagGraphValidator.EdgeRef(2L, 3L),
                new DagGraphValidator.EdgeRef(3L, 1L));

        assertThatThrownBy(() -> DagGraphValidator.validate(nodes, edges, 50, 20))
                .isInstanceOfSatisfying(DagGraphValidator.DagValidationException.class, ex -> {
                    assertThat(ex.getReason()).isEqualTo("CYCLE");
                    assertThat(ex.getCyclePath()).containsExactly(1L, 2L, 3L, 1L);
                });
    }

    @Test
    void selfLoopAndDuplicateEdgeAreRejected() {
        List<DagGraphValidator.NodeRef> nodes = nodes(2);
        assertThatThrownBy(() -> DagGraphValidator.validate(nodes,
                List.of(new DagGraphValidator.EdgeRef(1L, 1L)), 50, 20))
                .isInstanceOfSatisfying(DagGraphValidator.DagValidationException.class,
                        ex -> assertThat(ex.getReason()).isEqualTo("CYCLE"));
        assertThatThrownBy(() -> DagGraphValidator.validate(nodes,
                List.of(new DagGraphValidator.EdgeRef(1L, 2L), new DagGraphValidator.EdgeRef(1L, 2L)), 50, 20))
                .isInstanceOfSatisfying(DagGraphValidator.DagValidationException.class,
                        ex -> assertThat(ex.getReason()).isEqualTo("DUPLICATE_EDGE"));
        assertThatThrownBy(() -> DagGraphValidator.validate(nodes,
                List.of(new DagGraphValidator.EdgeRef(1L, 9L)), 50, 20))
                .isInstanceOfSatisfying(DagGraphValidator.DagValidationException.class,
                        ex -> assertThat(ex.getReason()).isEqualTo("UNKNOWN_EDGE_NODE"));
    }

    @Test
    void nodeCountBoundaryIsFifty() {
        List<DagGraphValidator.NodeRef> fifty = nodes(50);
        DagGraphValidator.Result ok = DagGraphValidator.validate(fifty, List.of(), 50, 20);
        assertThat(ok.topoOrder()).hasSize(50);
        assertThat(ok.maxDepth()).isEqualTo(1);

        assertThatThrownBy(() -> DagGraphValidator.validate(nodes(51), List.of(), 50, 20))
                .isInstanceOfSatisfying(DagGraphValidator.DagValidationException.class, ex -> {
                    assertThat(ex.getReason()).isEqualTo("TOO_MANY_NODES");
                    assertThat(ex.getDetail()).containsEntry("maxNodes", 50).containsEntry("nodeCount", 51);
                });
    }

    @Test
    void depthBoundaryIsTwentyNodesInLongestChain() {
        List<DagGraphValidator.NodeRef> twenty = nodes(20);
        List<DagGraphValidator.EdgeRef> chain20 = new ArrayList<>();
        for (long i = 1; i < 20; i++) {
            chain20.add(new DagGraphValidator.EdgeRef(i, i + 1));
        }
        DagGraphValidator.Result ok = DagGraphValidator.validate(twenty, chain20, 50, 20);
        assertThat(ok.maxDepth()).isEqualTo(20);

        List<DagGraphValidator.NodeRef> twentyOne = nodes(21);
        List<DagGraphValidator.EdgeRef> chain21 = new ArrayList<>();
        for (long i = 1; i < 21; i++) {
            chain21.add(new DagGraphValidator.EdgeRef(i, i + 1));
        }
        assertThatThrownBy(() -> DagGraphValidator.validate(twentyOne, chain21, 50, 20))
                .isInstanceOfSatisfying(DagGraphValidator.DagValidationException.class, ex -> {
                    assertThat(ex.getReason()).isEqualTo("TOO_DEEP");
                    assertThat(ex.getDetail()).containsEntry("maxDepth", 20).containsEntry("depth", 21);
                });
    }
}
