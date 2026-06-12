package com.amazon.aws.tray_app.instrumentation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PhaseStatsTest {

    @Test
    void phaseSummaryUsesDelimiterBetweenPhasesOnly() {
        PhaseStats stats = new PhaseStats();
        stats.recordPhase("copy", 2_000_000);
        stats.recordPhase("copy", 4_000_000);
        stats.recordPhase("query", 5_000_000);

        assertThat(stats.phaseSummary())
                .isEqualTo("copy: avg=3ms max=4ms total=6ms"
                        + " | query: avg=5ms max=5ms total=5ms");
    }

    @Test
    void phaseSummaryDescribesEmptyStats() {
        assertThat(new PhaseStats().phaseSummary()).isEqualTo("no phases recorded");
    }
}
