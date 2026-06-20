package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobCompletedEvent;
import com.amazon.aws.tray_app.source.task.result.ResultMergeService;
import com.amazon.aws.tray_app.source.task.result.exception.MergeCanceledException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Serializes partial-result insertion, final result merging, and completion-side
 * benchmark reporting for source jobs.
 *
 * <p>Worker and local completion requests should return without waiting for
 * DuckDB result insertion or the final combine query. Accepted results are
 * therefore submitted to a dedicated single-thread executor. Serial execution
 * is intentional: {@link ResultMergeService} owns one DuckDB connection and its
 * result count is also used to determine which callback received the final
 * missing task result.</p>
 *
 * <p>Every queued result carries its originating job id. This class first asks
 * {@link TaskAssignmentService} whether that job is still active, then passes
 * the id to {@link ResultMergeService} for an atomic ownership check when the
 * result is inserted. The second check closes the window in which a new job
 * could start after the assignment check but before insertion.</p>
 */
@Service
public class TaskResultRecorder implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(TaskResultRecorder.class);

    private final ResultMergeService resultMergeService;
    private final ApplicationEventPublisher eventPublisher;
    private final JobBenchmarkReporter benchmarkReporter;
    private final ExecutorService resultRecorder = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("result-recorder").daemon().factory());

    private PhaseStats resultStats = new PhaseStats();

    public TaskResultRecorder(ResultMergeService resultMergeService,
                              ApplicationEventPublisher eventPublisher,
                              JobBenchmarkReporter benchmarkReporter) {
        this.resultMergeService = resultMergeService;
        this.eventPublisher = eventPublisher;
        this.benchmarkReporter = benchmarkReporter;
    }

    public synchronized void start(UUID jobId) {
        resultMergeService.start(jobId);
        resultStats = new PhaseStats();
    }

    public synchronized void cancel(UUID jobId) {
        log.info("Canceling result recorder state for job {}", shortId(jobId));
        boolean reset = resultMergeService.cancel(jobId);
        resultStats = new PhaseStats();
        log.info("Result recorder state canceled for job {}; partialResultStoreReset={}",
                shortId(jobId), reset);
    }

    /**
     * Queues an already ownership-validated task result for asynchronous storage.
     */
    public void recordAsync(PendingTaskResult pending, TaskAssignmentService assignmentService) {
        resultRecorder.execute(() -> recordPendingResult(pending, assignmentService));
    }

    @Override
    public void destroy() {
        resultRecorder.shutdownNow();
    }

    private void recordPendingResult(PendingTaskResult pending, TaskAssignmentService assignmentService) {
        try {
            if (!assignmentService.isActiveJob(pending.jobId())) {
                log.warn("Ignoring result for task {} from worker {} because job {} is no longer active",
                        shortId(pending.task().taskId()), shortId(pending.workerId()), shortId(pending.jobId()));
                return;
            }

            long insertStart = System.nanoTime();
            boolean recorded = resultMergeService.addPartialResult(
                    pending.jobId(), pending.task().taskId(), pending.result());
            if (!recorded) {
                log.warn("Ignoring result for task {} from worker {} because job {} no longer owns the result store",
                        shortId(pending.task().taskId()), shortId(pending.workerId()), shortId(pending.jobId()));
                return;
            }
            recordResultPhase("result-insert", System.nanoTime() - insertStart);
            pending.task().markCompleted();
            completeJobIfDone(pending.jobId(), assignmentService);
        } catch (RuntimeException e) {
            assignmentService.markActiveJobFailed(pending.jobId(), "task " + shortId(pending.task().taskId())
                    + " result could not be recorded", e);
        }
    }

    private void completeJobIfDone(UUID jobId, TaskAssignmentService assignmentService) {
        assignmentService.completedJob(jobId, resultMergeService.partialResultCount())
                .ifPresent(job -> mergeCompletedJob(job, assignmentService));
    }

    private void mergeCompletedJob(Job job, TaskAssignmentService assignmentService) {
        log.info("All {} partial result(s) received for job {}; starting merge",
                job.tasks().size(), shortId(job.jobId()));

        long mergeMs;
        try {
            long t0 = System.nanoTime();
            resultMergeService.merge(job.combineSql());
            long mergeNanos = System.nanoTime() - t0;
            recordResultPhase("merge", mergeNanos);
            mergeMs = mergeNanos / 1_000_000;
            if (!assignmentService.markActiveJobCompleted(job.jobId())) {
                log.warn("Merge finished for job {} but the job is no longer active; skipping completion",
                        shortId(job.jobId()));
                return;
            }
            log.info("Job {} marked completed after merge", shortId(job.jobId()));
        } catch (MergeCanceledException e) {
            log.info("Merge stopped for canceled job {}", shortId(job.jobId()));
            return;
        } catch (RuntimeException e) {
            assignmentService.markActiveJobFailed(job.jobId(), "merge failed", e);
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

}
