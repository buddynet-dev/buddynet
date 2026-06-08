package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobCompletedEvent;
import com.amazon.aws.tray_app.source.task.result.ResultMergeService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Records partial task results and owns the completion-side benchmark work.
 */
@Service
public class TaskResultRecorder implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(TaskResultRecorder.class);

    private final ResultMergeService resultMergeService;
    private final ApplicationEventPublisher eventPublisher;
    private final JobBenchmarkReporter benchmarkReporter;
    private final ExecutorService resultRecorder = Executors.newSingleThreadExecutor(namedThreadFactory("result-recorder"));

    private PhaseStats resultStats = new PhaseStats();

    public TaskResultRecorder(ResultMergeService resultMergeService,
                              ApplicationEventPublisher eventPublisher,
                              JobBenchmarkReporter benchmarkReporter) {
        this.resultMergeService = resultMergeService;
        this.eventPublisher = eventPublisher;
        this.benchmarkReporter = benchmarkReporter;
    }

    public synchronized void start() {
        resultMergeService.start();
        resultStats = new PhaseStats();
    }

    public void recordAsync(PendingTaskResult pending, TaskCompletionContext completionContext) {
        resultRecorder.execute(() -> recordPendingResult(pending, completionContext));
    }

    @Override
    public void destroy() {
        resultRecorder.shutdownNow();
    }

    private void recordPendingResult(PendingTaskResult pending, TaskCompletionContext completionContext) {
        try {
            if (!completionContext.isActiveJob(pending.jobId())) {
                log.warn("Ignoring result for task {} from worker {} because job {} is no longer active",
                        shortId(pending.task().taskId()), shortId(pending.workerId()), shortId(pending.jobId()));
                return;
            }

            long insertStart = System.nanoTime();
            resultMergeService.addPartialResult(pending.task().taskId(), pending.result());
            recordResultPhase("result-insert", System.nanoTime() - insertStart);
            pending.task().markCompleted();
            completeJobIfDone(pending.jobId(), completionContext);
        } catch (RuntimeException e) {
            completionContext.markActiveJobFailed(pending.jobId(), "task " + shortId(pending.task().taskId())
                    + " result could not be recorded", e);
        }
    }

    private void completeJobIfDone(UUID jobId, TaskCompletionContext completionContext) {
        completionContext.markMergeSubmittedIfComplete(jobId, resultMergeService.partialResultCount())
                .ifPresent(job -> mergeCompletedJob(job, completionContext));
    }

    private void mergeCompletedJob(Job job, TaskCompletionContext completionContext) {
        log.info("All {} partial result(s) received for job {}; starting merge",
                job.tasks().size(), shortId(job.jobId()));

        long mergeMs;
        try {
            long t0 = System.nanoTime();
            resultMergeService.merge(job.combineSql());
            long mergeNanos = System.nanoTime() - t0;
            recordResultPhase("merge", mergeNanos);
            mergeMs = mergeNanos / 1_000_000;
            job.markCompleted();
            log.info("Job {} marked completed after merge", shortId(job.jobId()));
        } catch (RuntimeException e) {
            completionContext.markActiveJobFailed(job.jobId(), "merge failed", e);
            return;
        }

        CompletedJobBenchmark benchmark = benchmarkReporter.recordJobComplete(job, mergeMs);
        eventPublisher.publishEvent(new JobCompletedEvent(job.jobId()));
        benchmarkReporter.recordBaselineAndSourceResult(job, benchmark, resultStats);
    }

    private void recordResultPhase(String phase, long nanos) {
        resultStats.recordPhase(phase, nanos);
    }

    private String shortId(UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
    }

    private static ThreadFactory namedThreadFactory(String threadName) {
        return runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(true);
            return thread;
        };
    }
}
