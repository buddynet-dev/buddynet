package com.amazon.aws.trayapp.instrumentation;

import java.util.UUID;

/**
 * Extension point for timing collection. Callers record phases unconditionally;
 * the implementation decides whether to log, store, or ignore them.
 */
public interface TaskMetricsCollector {

    void recordTaskPhase(UUID taskId, String phase, long nanos, boolean isLocal);

    void recordDrainComplete(PhaseStats stats);

    void recordSourceResultComplete(PhaseStats stats);

    void recordJobComplete(BenchmarkConditions conditions, long wallMs, long mergeMs);

    void recordBaseline(BenchmarkConditions conditions, long wallMs, long baselineMs);
}
