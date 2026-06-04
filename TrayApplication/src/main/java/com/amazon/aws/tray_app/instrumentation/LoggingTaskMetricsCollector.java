package com.amazon.aws.tray_app.instrumentation;

import com.amazon.aws.tray_app.config.BenchmarkProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class LoggingTaskMetricsCollector implements TaskMetricsCollector {

    private static final Logger log = LoggerFactory.getLogger(LoggingTaskMetricsCollector.class);

    private final BenchmarkProperties config;

    public LoggingTaskMetricsCollector(BenchmarkProperties config) {
        this.config = config;
    }

    @Override
    public void recordTaskPhase(UUID taskId, String phase, long nanos, boolean isLocal) {
        if (!config.isEnabled()) return;
        log.debug("[{}] {}={}ms ({})",
                shortId(taskId), phase, nanos / 1_000_000, isLocal ? "local" : "remote");
    }

    @Override
    public void recordDrainComplete(PhaseStats stats) {
        if (!config.isEnabled()) return;
        log.info("[benchmark] drain: {}", stats.summary());
    }

    @Override
    public void recordJobComplete(BenchmarkConditions conditions, PhaseStats stats) {
        if (!config.isEnabled()) return;
        log.info("[benchmark] job complete — {}", conditions.summary());
        log.info("[benchmark] timing     — {}", stats.summary());
    }

    @Override
    public void recordBaseline(BenchmarkConditions conditions, long distributedNanos, long baselineNanos) {
        if (!config.isBaseline()) return;
        long distMs = distributedNanos / 1_000_000;
        long baseMs = baselineNanos / 1_000_000;
        long overheadMs = distMs - baseMs;
        long pct = baseMs > 0 ? (overheadMs * 100 / baseMs) : 0;
        log.info("[benchmark] baseline (local DuckDB, no chunking): {}ms", baseMs);
        log.info("[benchmark] distributed: {}ms | overhead: {}ms (+{}%)", distMs, overheadMs, pct);
    }

    private static String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }
}
