package com.amazon.aws.tray_app.instrumentation;

import java.util.UUID;

/**
 * Test double that ignores all metrics calls. Lets unit tests construct services that
 * depend on {@link TaskMetricsCollector} without pulling in the logging implementation
 * or Spring config.
 */
public class NoOpTaskMetricsCollector implements TaskMetricsCollector {

    @Override
    public void recordTaskPhase(UUID taskId, String phase, long nanos, boolean isLocal) {
        // no-op
    }

    @Override
    public void recordTaskBytes(UUID taskId, String phase, long bytes, boolean isLocal) {
        // no-op
    }

    @Override
    public void recordDrainComplete(PhaseStats stats) {
        // no-op
    }

    @Override
    public void recordSourceResultComplete(PhaseStats stats) {
        // no-op
    }

    @Override
    public void recordJobComplete(BenchmarkConditions conditions, long wallMs, long mergeMs) {
        // no-op
    }

    @Override
    public void recordBaseline(BenchmarkConditions conditions, long wallMs, long baselineMs) {
        // no-op
    }
}
