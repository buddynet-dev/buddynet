package com.amazon.aws.tray_app.worker.processor;

import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.worker.assignment.ClaimTaskService;
import com.amazon.aws.tray_app.worker.assignment.WorkerTaskAssignment;
import com.amazon.aws.tray_app.worker.discovery.SourcePollingQueue;
import com.amazon.aws.tray_app.worker.execution.TaskExecutionService;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.worker.status.WorkerStatusTracker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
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
    private final ExecutorService resultReporter = new ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(1),
            namedThreadFactory("remote-result-reporter"),
            new ThreadPoolExecutor.CallerRunsPolicy());
    private final ExecutorService prefetchExecutor = Executors.newSingleThreadExecutor(
            namedThreadFactory("worker-prefetch"));

    public RemoteTaskProcessor(ClaimTaskService claimTaskService,
                               TaskExecutionService taskExecutionService,
                               JobService jobService,
                               WorkerStatusTracker workerStatusTracker,
                               TaskMetricsCollector metricsCollector) {
        this.claimTaskService = claimTaskService;
        this.taskExecutionService = taskExecutionService;
        this.jobService = jobService;
        this.workerStatusTracker = workerStatusTracker;
        this.metricsCollector = metricsCollector;
    }

    /**
     * Drains advertised remote work until a local job appears or no source has
     * another immediately available task.
     */
    public void drainAvailableTasks(SourcePollingQueue sourcePollingQueue, PhaseStats stats) {
        CompletableFuture<Optional<WorkerTaskAssignment>> prefetch = null;
        String sourceUrl = null;
        try {
            while (!jobService.hasRunningJob()) {
                WorkerTaskAssignment task;

                if (prefetch != null) {
                    Optional<WorkerTaskAssignment> prefetchedTask = prefetch.join();
                    prefetch = null;
                    if (prefetchedTask.isEmpty()) {
                        continue;
                    }
                    task = prefetchedTask.get();
                } else {
                    sourceUrl = sourcePollingQueue.poll();
                    if (sourceUrl == null) {
                        return;
                    }
                    if (!sourcePollingQueue.isAdvertisedSource(sourceUrl)) {
                        continue;
                    }

                    Optional<WorkerTaskAssignment> claimed =
                            claimTaskService.claimAndDownloadChunk(sourceUrl);
                    if (claimed.isEmpty()) {
                        continue;
                    }
                    task = claimed.get();
                }

                if (shouldYieldRemoteTask(sourceUrl, sourcePollingQueue)) {
                    releaseRemoteTask(sourceUrl, task);
                    return;
                }

                if (!jobService.hasRunningJob()
                        && sourcePollingQueue.isAdvertisedSource(sourceUrl)) {
                    prefetch = startPrefetch(sourceUrl);
                }

                executeAndReport(sourceUrl, task, stats);

                if (prefetch == null) {
                    requeueSourceIfStillAvailable(sourcePollingQueue, sourceUrl);
                }
            }
        } finally {
            finishClaimedPrefetch(prefetch, sourceUrl, sourcePollingQueue, stats);
        }
    }

    private CompletableFuture<Optional<WorkerTaskAssignment>> startPrefetch(String sourceUrl) {
        return CompletableFuture.supplyAsync(
                () -> claimTaskService.claimAndDownloadChunk(sourceUrl),
                prefetchExecutor);
    }

    /**
     * A completed prefetch already owns a source assignment. Finish it rather
     * than leaking its downloaded file and waiting for assignment timeout.
     */
    private void finishClaimedPrefetch(CompletableFuture<Optional<WorkerTaskAssignment>> prefetch,
                                       String sourceUrl,
                                       SourcePollingQueue sourcePollingQueue,
                                       PhaseStats stats) {
        if (prefetch == null) {
            return;
        }

        prefetch.join().ifPresent(task -> {
            if (shouldYieldRemoteTask(sourceUrl, sourcePollingQueue)) {
                releaseRemoteTask(sourceUrl, task);
                return;
            }
            executeAndReport(sourceUrl, task, stats);
        });
    }

    private boolean shouldYieldRemoteTask(String sourceUrl,
                                          SourcePollingQueue sourcePollingQueue) {
        return jobService.hasRunningJob()
                || !workerStatusTracker.isEnabled()
                || Thread.currentThread().isInterrupted()
                || !sourcePollingQueue.isAdvertisedSource(sourceUrl);
    }

    private void releaseRemoteTask(String sourceUrl, WorkerTaskAssignment task) {
        boolean released = claimTaskService.releaseTask(sourceUrl, task);
        if (released) {
            log.info("Released remote task {} because higher-priority work became available",
                    shortId(task.taskId()));
        } else {
            log.warn("Could not release remote task {}; source timeout will recover the assignment",
                    shortId(task.taskId()));
        }
        taskExecutionService.discardRemote(task);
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
            long executeStart = System.nanoTime();
            QueryResult result = taskExecutionService.executeRemote(task, stats);
            long executeNanos = System.nanoTime() - executeStart;

            metricsCollector.recordTaskPhase(task.taskId(), "execute", executeNanos, false);
            stats.recordPhase("execute", executeNanos);

            long enqueueStart = System.nanoTime();
            resultReporter.execute(() -> reportResult(sourceUrl, task, result));
            long enqueueNanos = System.nanoTime() - enqueueStart;

            metricsCollector.recordTaskPhase(task.taskId(), "report-enqueue", enqueueNanos, false);
            stats.recordPhase("report-enqueue", enqueueNanos);
            stats.recordTask(false);
        } finally {
            workerStatusTracker.finishTask();
        }
    }

    private void reportResult(String sourceUrl,
                              WorkerTaskAssignment task,
                              QueryResult result) {
        long reportStart = System.nanoTime();
        boolean accepted = claimTaskService.reportTaskCompleted(sourceUrl, task, result);
        long reportNanos = System.nanoTime() - reportStart;

        metricsCollector.recordTaskPhase(task.taskId(), "report", reportNanos, false);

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

    private static ThreadFactory namedThreadFactory(String threadName) {
        return runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(true);
            return thread;
        };
    }

    @Override
    public void destroy() throws InterruptedException {
        resultReporter.shutdown();
        if (!resultReporter.awaitTermination(5, TimeUnit.SECONDS)) {
            resultReporter.shutdownNow();
        }

        prefetchExecutor.shutdownNow();
        if (!prefetchExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
            log.warn("Prefetch executor did not terminate within 5s of shutdown");
        }
    }
}
