package com.amazon.aws.tray_app.instrumentation;

import java.util.LinkedHashMap;
import java.util.LongSummaryStatistics;
import java.util.Map;

/**
 * Accumulates per-phase timing for one drain cycle. Not thread-safe — owned by
 * the single worker thread and discarded after each drain.
 */
public class PhaseStats {

    private final Map<String, LongSummaryStatistics> phases = new LinkedHashMap<>();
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
        });
    }
}
