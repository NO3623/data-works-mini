package com.dwm.dag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DagStateAggregatorTest {

    @Test
    void stopOnFailureNeverProducesPartialSuccess() {
        assertThat(DagStateAggregator.aggregateTerminal(DagFailurePolicy.STOP_ON_FAILURE,
                List.of(DagNodeStatus.FAILED, DagNodeStatus.SUCCESS)))
                .isEqualTo(DagRunStatus.FAILED);
        assertThat(DagStateAggregator.aggregateTerminal(DagFailurePolicy.STOP_ON_FAILURE,
                List.of(DagNodeStatus.FAILED, DagNodeStatus.SKIPPED)))
                .isEqualTo(DagRunStatus.FAILED);
    }

    @Test
    void continueOnFailureWithSuccessAndFailureIsPartialSuccess() {
        assertThat(DagStateAggregator.aggregateTerminal(DagFailurePolicy.CONTINUE_ON_FAILURE,
                List.of(DagNodeStatus.FAILED, DagNodeStatus.SKIPPED, DagNodeStatus.SUCCESS)))
                .isEqualTo(DagRunStatus.PARTIAL_SUCCESS);
        assertThat(DagStateAggregator.aggregateTerminal(DagFailurePolicy.CONTINUE_ON_FAILURE,
                List.of(DagNodeStatus.FAILED, DagNodeStatus.SKIPPED)))
                .isEqualTo(DagRunStatus.FAILED);
    }

    @Test
    void terminalPriorityIsFailedThenCancelledThenInterruptedThenPartialThenSuccess() {
        assertThat(DagStateAggregator.aggregateTerminal(DagFailurePolicy.STOP_ON_FAILURE,
                List.of(DagNodeStatus.FAILED, DagNodeStatus.CANCELLED, DagNodeStatus.SUCCESS)))
                .isEqualTo(DagRunStatus.FAILED);
        assertThat(DagStateAggregator.aggregateTerminal(DagFailurePolicy.STOP_ON_FAILURE,
                List.of(DagNodeStatus.CANCELLED, DagNodeStatus.INTERRUPTED, DagNodeStatus.SUCCESS)))
                .isEqualTo(DagRunStatus.CANCELLED);
        assertThat(DagStateAggregator.aggregateTerminal(DagFailurePolicy.STOP_ON_FAILURE,
                List.of(DagNodeStatus.INTERRUPTED, DagNodeStatus.SUCCESS)))
                .isEqualTo(DagRunStatus.INTERRUPTED);
        // CANCELLED 优先于 PARTIAL_SUCCESS
        assertThat(DagStateAggregator.aggregateTerminal(DagFailurePolicy.CONTINUE_ON_FAILURE,
                List.of(DagNodeStatus.FAILED, DagNodeStatus.SUCCESS, DagNodeStatus.CANCELLED)))
                .isEqualTo(DagRunStatus.CANCELLED);
        assertThat(DagStateAggregator.aggregateTerminal(DagFailurePolicy.CONTINUE_ON_FAILURE,
                List.of(DagNodeStatus.FAILED, DagNodeStatus.SUCCESS, DagNodeStatus.INTERRUPTED)))
                .isEqualTo(DagRunStatus.INTERRUPTED);
        assertThat(DagStateAggregator.aggregateTerminal(DagFailurePolicy.STOP_ON_FAILURE,
                List.of(DagNodeStatus.SUCCESS, DagNodeStatus.SKIPPED)))
                .isEqualTo(DagRunStatus.SUCCESS);
        assertThat(DagStateAggregator.aggregateTerminal(DagFailurePolicy.STOP_ON_FAILURE,
                List.of(DagNodeStatus.SKIPPED)))
                .isEqualTo(DagRunStatus.SUCCESS);
    }
}
