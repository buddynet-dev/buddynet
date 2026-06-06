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
    public void recordTaskBytes(UUID taskId, String phase, long bytes, boolean isLocal) {
        if (!config.isEnabled()) return;
        log.debug("[{}] {}={}MB ({})",
                shortId(taskId), phase, bytes / 1024 / 1024, isLocal ? "local" : "remote");
    }

    @Override
    public void recordDrainComplete(PhaseStats stats) {
        if (!config.isEnabled()) return;
        log.info("[benchmark] drain: {}", stats.summary());
    }

    @Override
    public void recordSourceResultComplete(PhaseStats stats) {
        if (!config.isEnabled()) return;
        log.info("[benchmark] source result: {}", stats.phaseSummary());
    }

    @Override
    public void recordJobComplete(BenchmarkConditions conditions, long wallMs, long mergeMs) {
        if (!config.isEnabled()) return;
        log.info("[benchmark] job complete — {} | wall={}ms | merge={}ms",
                conditions.summary(), wallMs, mergeMs);
    }

    @Override
    public void recordBaseline(BenchmarkConditions conditions, long wallMs, long baselineMs) {
        if (!config.isBaseline()) return;
        long overheadMs = wallMs - baselineMs;
        long pct = baselineMs > 0 ? (overheadMs * 100 / baselineMs) : 0;
        log.info("[benchmark] baseline (local DuckDB, no chunking): {}ms", baselineMs);
        log.info("[benchmark] distributed: {}ms | overhead: {}ms (+{}%)", wallMs, overheadMs, pct);
    }

    private static String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }
}
