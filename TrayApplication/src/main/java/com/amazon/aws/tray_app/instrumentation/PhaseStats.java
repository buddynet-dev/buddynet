package com.amazon.aws.tray_app.instrumentation;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.LongSummaryStatistics;
import java.util.Map;

/**
 * Accumulates per-phase timing for one drain cycle. Not thread-safe - owned by
 * the single worker thread and discarded after each drain.
 */
public class PhaseStats {

    private final Map<String, LongSummaryStatistics> phases = new LinkedHashMap<>();
    private final Map<String, LongSummaryStatistics> phaseBytes = new LinkedHashMap<>();
    private final long startedNanos = System.nanoTime();
    private int localCount;
    private int remoteCount;

    public void recordTask(boolean isLocal) {
        if (isLocal) localCount++;
        else remoteCount++;
    }

    public void recordPhase(String phase, long nanos) {
        phases.computeIfAbsent(phase, k -> new LongSummaryStatistics())
              .accept(nanos / 1_000_000);
    }

    public void recordBytes(String phase, long bytes) {
        phaseBytes.computeIfAbsent(phase, k -> new LongSummaryStatistics())
                .accept(bytes);
    }

    public boolean hasData() {
        return !phases.isEmpty();
    }

    public int totalTasks() {
        return localCount + remoteCount;
    }

    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append("tasks=").append(totalTasks())
          .append(" (local=").append(localCount)
          .append(" remote=").append(remoteCount).append(")");

        appendUtilization(sb);

        appendPhaseSummary(sb);
        return sb.toString();
    }

    public String phaseSummary() {
        StringBuilder sb = new StringBuilder();
        appendPhaseSummary(sb);
        return sb.isEmpty() ? "no phases recorded" : sb.substring(3);
    }

    private void appendPhaseSummary(StringBuilder sb) {
        phases.forEach((phase, s) -> {
            if (s.getCount() == 0) return;
            long avg = s.getCount() > 0 ? s.getSum() / s.getCount() : 0;
            sb.append(" | ").append(phase)
              .append(": avg=").append(avg).append("ms")
              .append(" max=").append(s.getMax()).append("ms")
              .append(" total=").append(s.getSum()).append("ms");

            LongSummaryStatistics bytes = phaseBytes.get(phase);
            if (bytes != null && bytes.getCount() > 0) {
                sb.append(" bytes=").append(bytes.getSum() / 1024 / 1024).append("MB");
                if (s.getSum() > 0) {
                    double mbps = (bytes.getSum() / (1024.0 * 1024.0)) / (s.getSum() / 1000.0);
                    sb.append(" throughput=").append(String.format(Locale.ROOT, "%.1fMB/s", mbps));
                }
            }
        });
    }

    private void appendUtilization(StringBuilder sb) {
        long wallMs = (System.nanoTime() - startedNanos) / 1_000_000;
        long busyMs = phases.getOrDefault("execute", new LongSummaryStatistics()).getSum();
        long idleMs = Math.max(0, wallMs - busyMs);
        long utilPct = wallMs > 0 ? Math.min(100, busyMs * 100 / wallMs) : 0;
        sb.append(" | util=").append(utilPct).append("%")
                .append(" busy=").append(busyMs).append("ms")
                .append(" idle=").append(idleMs).append("ms")
                .append(" wall=").append(wallMs).append("ms");
    }
}
