package com.amazon.aws.trayapp.worker.processor;

import com.amazon.aws.trayapp.instrumentation.PhaseStats;
import com.amazon.aws.trayapp.instrumentation.TaskMetricsCollector;
import com.amazon.aws.trayapp.source.job.JobService;
import com.amazon.aws.trayapp.source.query.dto.ResultTransportFormat;
import com.amazon.aws.trayapp.worker.assignment.ClaimTaskService;
import com.amazon.aws.trayapp.worker.assignment.RemoteWorkResult;
import com.amazon.aws.trayapp.worker.assignment.WorkerTaskAssignment;
import com.amazon.aws.trayapp.worker.discovery.SourcePollingQueue;
import com.amazon.aws.trayapp.worker.execution.TaskExecutionService;
import com.amazon.aws.trayapp.worker.recovery.RemoteTaskReleaseRecovery;
import com.amazon.aws.trayapp.worker.result.QueryResult;
import com.amazon.aws.trayapp.worker.result.QueryResultArtifact;
import com.amazon.aws.trayapp.worker.status.WorkerStatusTracker;
import com.amazon.aws.trayapp.config.WorkerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Claims, executes, and reports tasks owned by remote source nodes.
 *
 * <p>The processor keeps a single prefetched claim in flight while the current
 * task executes. This overlaps network download with DuckDB work but still
 * executes only one task at a time. Result reporting uses a separate serial
 * executor so the worker can continue with the already downloaded task.</p>
 */
@Component
public class RemoteTaskProcessor implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RemoteTaskProcessor.class);

    private final ClaimTaskService claimTaskService;
    private final TaskExecutionService taskExecutionService;
    private final JobService jobService;
    private final WorkerStatusTracker workerStatusTracker;
    private final TaskMetricsCollector metricsCollector;
    private final RemoteTaskReleaseRecovery taskReleaseRecovery;
    private final ExecutorService resultReporter;
    private final ExecutorService prefetchExecutor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("worker-prefetch").daemon().factory());

    @Autowired
    public RemoteTaskProcessor(ClaimTaskService claimTaskService,
                               TaskExecutionService taskExecutionService,
                               JobService jobService,
                               WorkerStatusTracker workerStatusTracker,
                               TaskMetricsCollector metricsCollector,
                               RemoteTaskReleaseRecovery taskReleaseRecovery,
                               WorkerProperties workerProperties) {
        this(claimTaskService, taskExecutionService, jobService, workerStatusTracker,
                metricsCollector, taskReleaseRecovery,
                workerProperties.getResults().getReporterThreads());
    }

    public RemoteTaskProcessor(ClaimTaskService claimTaskService,
                               TaskExecutionService taskExecutionService,
                               JobService jobService,
                               WorkerStatusTracker workerStatusTracker,
                               TaskMetricsCollector metricsCollector,
                               RemoteTaskReleaseRecovery taskReleaseRecovery,
                               int resultReporterThreads) {
        this.claimTaskService = claimTaskService;
        this.taskExecutionService = taskExecutionService;
        this.jobService = jobService;
        this.workerStatusTracker = workerStatusTracker;
        this.metricsCollector = metricsCollector;
        this.taskReleaseRecovery = taskReleaseRecovery;
        this.resultReporter = resultReporter(resultReporterThreads);
        log.info("Remote result reporter threads: {}", resultReporterThreads);
    }

    private ExecutorService resultReporter(int threads) {
        if (threads < 1) {
            throw new IllegalArgumentException(
                    "worker.results.reporter-threads must be at least 1");
        }
        return new ThreadPoolExecutor(
                threads,
                threads,
                0,
                TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                Thread.ofPlatform()
                        .name("remote-result-reporter-", 0)
                        .daemon()
                        .factory());
    }

    /**
     * Drains advertised remote work until a local job appears or no source has
     * another immediately available task.
     */
    public long drainAvailableTasks(SourcePollingQueue sourcePollingQueue, PhaseStats stats) {
        CompletableFuture<RemoteWorkResult> prefetch = null;
        String sourceUrl = null;
        try {
            while (!jobService.hasRunningJob()) {
                RemoteWorkResult work;

                if (prefetch != null) {
                    work = prefetch.join();
                    prefetch = null;
                } else {
                    sourceUrl = sourcePollingQueue.poll();
                    if (sourceUrl == null) {
                        return sourcePollingQueue.millisUntilNextReady();
                    }
                    if (!sourcePollingQueue.isAdvertisedSource(sourceUrl)) {
                        continue;
                    }
                    String polledSourceUrl = sourceUrl;
                    work = claimTaskService.pollWork(
                            polledSourceUrl,
                            () -> shouldStopRemoteWork(
                                    polledSourceUrl,
                                    sourcePollingQueue));
                }

                if (work instanceof RemoteWorkResult.Staged) {
                    sourcePollingQueue.requeueIfAdvertisedSource(sourceUrl);
                    continue;
                }
                if (work instanceof RemoteWorkResult.RetryAfter retry) {
                    sourcePollingQueue.requeueAfter(sourceUrl, retry.delayMillis());
                    continue;
                }
                if (work instanceof RemoteWorkResult.NoWork) {
                    continue;
                }
                if (work instanceof RemoteWorkResult.SourceUnavailable) {
                    retireSource(sourcePollingQueue, sourceUrl);
                    continue;
                }

                WorkerTaskAssignment task =
                        ((RemoteWorkResult.Execution) work).task();
                if (shouldStopRemoteWork(sourceUrl, sourcePollingQueue)) {
                    releaseRemoteTask(sourceUrl, task);
                    return sourcePollingQueue.millisUntilNextReady();
                }

                if (!jobService.hasRunningJob()
                        && sourcePollingQueue.isAdvertisedSource(sourceUrl)) {
                    prefetch = startPrefetch(sourceUrl, sourcePollingQueue);
                }

                executeAndReport(sourceUrl, task, stats);

                if (prefetch == null) {
                    requeueSourceIfStillAvailable(sourcePollingQueue, sourceUrl);
                }
            }
        } finally {
            finishClaimedPrefetch(prefetch, sourceUrl, sourcePollingQueue, stats);
        }
        return sourcePollingQueue.millisUntilNextReady();
    }

    private CompletableFuture<RemoteWorkResult> startPrefetch(
            String sourceUrl,
            SourcePollingQueue sourcePollingQueue) {
        return CompletableFuture.supplyAsync(
                () -> claimTaskService.pollWork(
                        sourceUrl,
                        () -> shouldStopRemoteWork(
                                sourceUrl,
                                sourcePollingQueue)),
                prefetchExecutor);
    }

    /**
     * A completed prefetch already owns a source assignment. Finish it rather
     * than leaking its downloaded file and waiting for assignment timeout.
     */
    private void finishClaimedPrefetch(CompletableFuture<RemoteWorkResult> prefetch,
                                       String sourceUrl,
                                       SourcePollingQueue sourcePollingQueue,
                                       PhaseStats stats) {
        if (prefetch == null) {
            return;
        }

        RemoteWorkResult work = prefetch.join();
        if (work instanceof RemoteWorkResult.Execution execution) {
            WorkerTaskAssignment task = execution.task();
            if (shouldStopRemoteWork(sourceUrl, sourcePollingQueue)) {
                releaseRemoteTask(sourceUrl, task);
                return;
            }
            executeAndReport(sourceUrl, task, stats);
            return;
        }
        if (work instanceof RemoteWorkResult.Staged) {
            sourcePollingQueue.requeueIfAdvertisedSource(sourceUrl);
        } else if (work instanceof RemoteWorkResult.RetryAfter retry) {
            sourcePollingQueue.requeueAfter(sourceUrl, retry.delayMillis());
        } else if (work instanceof RemoteWorkResult.SourceUnavailable) {
            retireSource(sourcePollingQueue, sourceUrl);
        }
    }

    private void retireSource(SourcePollingQueue sourcePollingQueue,
                              String sourceUrl) {
        sourcePollingQueue.remove(sourceUrl);
        claimTaskService.invalidateSource(sourceUrl);
        log.info("Source {} reported no remaining worker-visible work", sourceUrl);
    }

    private boolean shouldStopRemoteWork(
            String sourceUrl,
            SourcePollingQueue sourcePollingQueue) {
        return jobService.hasRunningJob()
                || !workerStatusTracker.isEnabled()
                || Thread.currentThread().isInterrupted()
                || !sourcePollingQueue.isAdvertisedSource(sourceUrl);
    }

    private void releaseRemoteTask(String sourceUrl, WorkerTaskAssignment task) {
        taskExecutionService.discardRemote(task);
        taskReleaseRecovery.releaseAsync(sourceUrl, task);
    }

    private void requeueSourceIfStillAvailable(SourcePollingQueue sourcePollingQueue,
                                                String sourceUrl) {
        if (!jobService.hasRunningJob()) {
            sourcePollingQueue.requeueIfAdvertisedSource(sourceUrl);
        }
    }

    private void executeAndReport(String sourceUrl,
                                  WorkerTaskAssignment task,
                                  PhaseStats stats) {
        workerStatusTracker.startTask(task.taskId(), sourceUrl);
        try {
            if (task.executionPlan().resultTransportFormat()
                    == ResultTransportFormat.ARROW_IPC_STREAM) {
                executeAndReportArrow(sourceUrl, task, stats);
                return;
            }

            long executeStart = System.nanoTime();
            QueryResult result = taskExecutionService.executeRemote(task, stats);
            long executeNanos = System.nanoTime() - executeStart;

            recordExecution(task, stats, executeNanos);
            long enqueueStart = System.nanoTime();
            resultReporter.execute(() -> reportResult(sourceUrl, task, result));
            recordEnqueue(task, stats, enqueueStart);
        } catch (RuntimeException e) {
            log.warn("Remote task {} failed, handing it back: {}", shortId(task.taskId()), e.getMessage());
            releaseRemoteTask(sourceUrl, task);
        } finally {
            workerStatusTracker.finishTask();
        }
    }

    private void executeAndReportArrow(String sourceUrl,
                                       WorkerTaskAssignment task,
                                       PhaseStats stats) {
        long executeStart = System.nanoTime();
        QueryResultArtifact artifact =
                taskExecutionService.executeRemoteArrow(task, stats);
        long executeNanos = System.nanoTime() - executeStart;

        recordExecution(task, stats, executeNanos);
        long enqueueStart = System.nanoTime();
        try {
            resultReporter.execute(new ArrowReportTask(
                    sourceUrl,
                    task,
                    artifact));
        } catch (RuntimeException e) {
            closeArtifact(artifact);
            throw e;
        }
        recordEnqueue(task, stats, enqueueStart);
    }

    private void recordExecution(WorkerTaskAssignment task,
                                 PhaseStats stats,
                                 long executeNanos) {
        metricsCollector.recordTaskPhase(task.taskId(), "execute", executeNanos, false);
        stats.recordPhase("execute", executeNanos);
    }

    private void recordEnqueue(WorkerTaskAssignment task,
                               PhaseStats stats,
                               long enqueueStart) {
        long enqueueNanos = System.nanoTime() - enqueueStart;
        metricsCollector.recordTaskPhase(task.taskId(), "report-enqueue", enqueueNanos, false);
        stats.recordPhase("report-enqueue", enqueueNanos);
        stats.recordTask(false);
    }

    private void reportResult(String sourceUrl,
                              WorkerTaskAssignment task,
                              QueryResult result) {
        long reportStart = System.nanoTime();
        boolean accepted = claimTaskService.reportTaskCompleted(sourceUrl, task, result);
        long reportNanos = System.nanoTime() - reportStart;

        metricsCollector.recordTaskPhase(task.taskId(), "report", reportNanos, false);
        logReportOutcome(task, accepted, reportNanos);
    }

    private void reportArrowResult(String sourceUrl,
                                   WorkerTaskAssignment task,
                                   QueryResultArtifact artifact) {
        try (artifact) {
            long reportStart = System.nanoTime();
            boolean accepted = claimTaskService.reportTaskArtifact(
                    sourceUrl,
                    task,
                    artifact);
            long reportNanos = System.nanoTime() - reportStart;

            metricsCollector.recordTaskPhase(task.taskId(), "report", reportNanos, false);
            logReportOutcome(task, accepted, reportNanos);
        } catch (java.io.IOException e) {
            log.warn("Failed to delete Arrow result artifact {}: {}",
                    artifact.path(), e.getMessage());
        }
    }

    private void closeArtifact(QueryResultArtifact artifact) {
        try {
            artifact.close();
        } catch (java.io.IOException e) {
            log.warn("Failed to delete unqueued Arrow result artifact {}: {}",
                    artifact.path(), e.getMessage());
        }
    }

    private void logReportOutcome(WorkerTaskAssignment task,
                                  boolean accepted,
                                  long reportNanos) {
        if (accepted) {
            workerStatusTracker.markTaskCompleted(task.taskId());
            log.info("Worker task {} report accepted by source node in {}ms",
                    shortId(task.taskId()), reportNanos / 1_000_000);
        } else {
            log.warn("Worker task {} finished locally but source node did not accept the result after {}ms",
                    shortId(task.taskId()), reportNanos / 1_000_000);
        }
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

    @Override
    public void destroy() throws InterruptedException {
        resultReporter.shutdown();
        if (!resultReporter.awaitTermination(5, TimeUnit.SECONDS)) {
            for (Runnable abandoned : resultReporter.shutdownNow()) {
                if (abandoned instanceof ArrowReportTask task) {
                    closeArtifact(task.artifact);
                }
            }
        }

        prefetchExecutor.shutdownNow();
        if (!prefetchExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
            log.warn("Prefetch executor did not terminate within 5s of shutdown");
        }
    }

    private final class ArrowReportTask implements Runnable {

        private final String sourceUrl;
        private final WorkerTaskAssignment task;
        private final QueryResultArtifact artifact;

        private ArrowReportTask(String sourceUrl,
                                WorkerTaskAssignment task,
                                QueryResultArtifact artifact) {
            this.sourceUrl = sourceUrl;
            this.task = task;
            this.artifact = artifact;
        }

        @Override
        public void run() {
            reportArrowResult(sourceUrl, task, artifact);
        }
    }
}
