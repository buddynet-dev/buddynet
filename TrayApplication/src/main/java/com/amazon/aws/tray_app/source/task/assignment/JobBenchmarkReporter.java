package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.instrumentation.BenchmarkConditions;
import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.source.benchmark.BaselineBenchmarkService;
import com.amazon.aws.tray_app.source.job.Job;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;

@Service
public class JobBenchmarkReporter {

    private final TaskMetricsCollector metricsCollector;
    private final BaselineBenchmarkService baselineBenchmarkService;

    public JobBenchmarkReporter(TaskMetricsCollector metricsCollector,
                                BaselineBenchmarkService baselineBenchmarkService) {
        this.metricsCollector = metricsCollector;
        this.baselineBenchmarkService = baselineBenchmarkService;
    }

    public CompletedJobBenchmark recordJobComplete(Job job, long mergeMs) {
        long wallMs = Duration.between(job.startedAt(), Instant.now()).toMillis();
        BenchmarkConditions conditions = buildConditions(job);
        metricsCollector.recordJobComplete(conditions, wallMs, mergeMs);
        return new CompletedJobBenchmark(conditions, wallMs);
    }

    public void recordBaselineAndSourceResult(Job job, CompletedJobBenchmark benchmark, PhaseStats resultStats) {
        if (!job.tasks().isEmpty()) {
            long baselineStart = System.nanoTime();
            long baselineMs = baselineBenchmarkService.runBaselineMs(
                    job.filePath(), job.schema(), job.tasks().get(0).perChunkSql());
            resultStats.recordPhase("baseline", System.nanoTime() - baselineStart);
            if (baselineMs >= 0) {
                metricsCollector.recordBaseline(benchmark.conditions(), benchmark.wallMs(), baselineMs);
            }
        }
        metricsCollector.recordSourceResultComplete(resultStats);
    }

    private BenchmarkConditions buildConditions(Job job) {
        long fileSizeBytes = 0;
        try {
            fileSizeBytes = Files.size(job.filePath());
        } catch (IOException ignored) {
        }
        String query = job.combineSql().length() > 80
                ? job.combineSql().substring(0, 80) + "..."
                : job.combineSql();
        return new BenchmarkConditions(
                job.filePath(), fileSizeBytes, job.chunkSizeBytes(),
                job.tasks().size(), 0, 0, query);
    }
}

record CompletedJobBenchmark(BenchmarkConditions conditions, long wallMs) {
}
