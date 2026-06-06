package com.amazon.aws.tray_app.instrumentation;

import java.util.UUID;

/**
 * Extension point for task timing collection. Callers record phases
 * unconditionally — implementations decide whether to log, store, or ignore.
 *
 * <p>DEBUG per-task: {@link #recordTaskPhase} — off by default.
 * INFO per-drain:  {@link #recordDrainComplete} — always on when enabled.
 * INFO per-job:    {@link #recordJobComplete} — wired in CP5.
 * INFO baseline:   {@link #recordBaseline} — wired in CP6.
 */
public interface TaskMetricsCollector {

    void recordTaskPhase(UUID taskId, String phase, long nanos, boolean isLocal);

    void recordTaskBytes(UUID taskId, String phase, long bytes, boolean isLocal);

    void recordDrainComplete(PhaseStats stats);

    void recordSourceResultComplete(PhaseStats stats);

    void recordJobComplete(BenchmarkConditions conditions, long wallMs, long mergeMs);

    void recordBaseline(BenchmarkConditions conditions, long wallMs, long baselineMs);
}
