package com.dwm.monitor;

import com.dwm.dag.DagRun;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DagStuckCalculatorTest {

    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");

    @Test
    void stuckThresholdIsStrictlyGreaterThanConfiguredSeconds() {
        DagRun exact = run(1L, 5L, NOW.minusSeconds(900));
        DagRun over = run(2L, 5L, NOW.minusSeconds(901));
        DagRun fresh = run(3L, 5L, NOW.minusSeconds(10));

        assertThat(DagStuckCalculator.ageSeconds(exact, NOW)).isEqualTo(900);
        assertThat(DagStuckCalculator.stuckRuns(List.of(exact, fresh), NOW, 900, 5L)).isEmpty();
        assertThat(DagStuckCalculator.maxStuckSeconds(List.of(exact, fresh), NOW, 900)).isZero();

        List<MonitorViews.StuckRunView> stuck = DagStuckCalculator.stuckRuns(List.of(exact, over, fresh), NOW, 900, 5L);
        assertThat(stuck).hasSize(1);
        assertThat(stuck.get(0).runId()).isEqualTo(2L);
        assertThat(stuck.get(0).ageSeconds()).isEqualTo(901);
        assertThat(DagStuckCalculator.maxStuckSeconds(List.of(exact, over, fresh), NOW, 900)).isEqualTo(901);
    }

    @Test
    void teamFilterAndCreatedAtFallbackAreApplied() {
        DagRun teamA = run(1L, 5L, NOW.minusSeconds(1500));
        DagRun teamB = run(2L, 6L, NOW.minusSeconds(2000));
        DagRun noStart = new DagRun();
        noStart.setId(3L);
        noStart.setDagId(30L);
        noStart.setTeamId(5L);
        noStart.setStatus("QUEUED");
        noStart.setCreatedAt(NOW.minusSeconds(1000));

        assertThat(DagStuckCalculator.stuckRuns(List.of(teamA, teamB), NOW, 900, 5L))
                .extracting(MonitorViews.StuckRunView::runId).containsExactly(1L);
        assertThat(DagStuckCalculator.maxStuckSeconds(List.of(teamA, noStart), NOW, 900)).isEqualTo(1500);
        assertThat(DagStuckCalculator.ageSeconds(noStart, NOW)).isEqualTo(1000);
        assertThat(DagStuckCalculator.ageSeconds(null, NOW)).isZero();
        assertThat(DagStuckCalculator.maxStuckSeconds(null, NOW, 900)).isZero();
    }

    private static DagRun run(Long id, Long teamId, Instant startedAt) {
        DagRun run = new DagRun();
        run.setId(id);
        run.setDagId(id + 10);
        run.setTeamId(teamId);
        run.setStatus("RUNNING");
        run.setStartedAt(startedAt);
        return run;
    }
}
