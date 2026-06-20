package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.instrumentation.BenchmarkConditions;
import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.source.benchmark.BaselineBenchmarkService;
import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.task.model.Task;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;

/**
 * Produces the job-level benchmark records emitted after a distributed job has
 * finished merging.
 *
 * <p>This responsibility is kept out of {@link TaskResultRecorder} so the
 * completion pipeline only coordinates result storage and job state. The
 * reporter derives immutable benchmark conditions from the completed job,
 * records distributed wall and merge time, optionally runs the local DuckDB
 * baseline, and finally emits the accumulated source-result phase summary.</p>
 *
 * <p>The baseline runs after {@code JobCompletedEvent} is published by the
 * caller. This keeps cleanup and externally visible job completion outside the
 * baseline duration while still including the baseline in source-side
 * diagnostic phase statistics.</p>
 */
@Service
public class JobBenchmarkReporter {

    private final TaskMetricsCollector metricsCollector;
    private final BaselineBenchmarkService baselineBenchmarkService;

    public JobBenchmarkReporter(TaskMetricsCollector metricsCollector,
                                BaselineBenchmarkService baselineBenchmarkService) {
        this.metricsCollector = metricsCollector;
        this.baselineBenchmarkService = baselineBenchmarkService;
    }

    /**
     * Captures distributed completion metrics before any optional baseline work
     * begins.
     */
    public CompletedJobBenchmark recordJobComplete(Job job, long mergeMs) {
        long wallMs = Duration.between(job.startedAt(), Instant.now()).toMillis();
        BenchmarkConditions conditions = buildConditions(job);
        metricsCollector.recordJobComplete(conditions, wallMs, mergeMs);
        return new CompletedJobBenchmark(conditions, wallMs);
    }

    /**
     * Runs the optional single-node baseline and publishes the final source-side
     * phase summary. Empty-task jobs skip the baseline because there is no
     * per-chunk SQL statement to execute.
     */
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
        int localTasks = (int) job.tasks().stream()
                .filter(Task::assignedLocally)
                .count();
        return new BenchmarkConditions(
                job.filePath(), fileSizeBytes, job.chunkSizeBytes(),
                job.tasks().size(), localTasks, job.tasks().size() - localTasks, query);
    }
}

/**
 * Snapshot passed between the two benchmark-reporting stages so baseline
 * comparison uses the exact conditions and wall time recorded at job completion.
 */
record CompletedJobBenchmark(BenchmarkConditions conditions, long wallMs) {
}
