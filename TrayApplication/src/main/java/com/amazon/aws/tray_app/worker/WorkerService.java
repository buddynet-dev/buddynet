package com.amazon.aws.tray_app.worker;

import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.registration.dto.HeartbeatResponse;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.tray_app.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.tray_app.worker.event.LocalWorkAvailableEvent;
import com.amazon.aws.tray_app.worker.execution.TaskExecutionService;
import com.amazon.aws.tray_app.worker.assignment.ClaimTaskService;
import com.amazon.aws.tray_app.worker.assignment.WorkerTaskAssignment;
import com.amazon.aws.tray_app.worker.discovery.SourcePollingQueue;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.worker.status.WorkerStatusTracker;
import com.amazon.aws.tray_app.worker.status.WorkerStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * Coordinates worker-side task claiming, execution, and result reporting.
 */
@Service
public class WorkerService implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(WorkerService.class);

    private final SourcePollingQueue sourcePollingQueue = new SourcePollingQueue();
    private final Semaphore workSignal = new Semaphore(0);
    private final WorkerStatusTracker workerStatusTracker;
    private final ClaimTaskService claimTaskService;
    private final TaskExecutionService taskExecutionService;
    private final TaskAssignmentService taskAssignmentService;
    private final JobService jobService;
    private final TaskMetricsCollector metricsCollector;
    private final UUID workerId;
    private final ExecutorService remoteResultReporter = Executors.newSingleThreadExecutor(
            namedThreadFactory("remote-result-reporter"));
    private final ExecutorService prefetchExecutor = Executors.newSingleThreadExecutor(
            namedThreadFactory("worker-prefetch"));

    private Thread workerThread;

    public WorkerService(ClaimTaskService claimTaskService,
                         TaskExecutionService taskExecutionService,
                         TaskAssignmentService taskAssignmentService,
                         JobService jobService,
                         WorkerStatusTracker workerStatusTracker,
                         NodeIdentityService nodeIdentityService,
                         TaskMetricsCollector metricsCollector) {
        this.claimTaskService = claimTaskService;
        this.taskExecutionService = taskExecutionService;
        this.taskAssignmentService = taskAssignmentService;
        this.jobService = jobService;
        this.workerId = nodeIdentityService.getNodeId();
        this.workerStatusTracker = workerStatusTracker;
        this.metricsCollector = metricsCollector;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        workerThread = new Thread(this::workerLoop, "worker-execution");
        workerThread.setDaemon(true);
        workerThread.start();
        log.info("Worker execution thread started for worker {}", shortId(workerId));
    }

    @Override
    public void destroy() throws InterruptedException {
        if (workerThread != null) {
            workerThread.interrupt();
            workerThread.join(5000);
        }

        remoteResultReporter.shutdown();
        if (!remoteResultReporter.awaitTermination(5, TimeUnit.SECONDS)) {
            remoteResultReporter.shutdownNow();
        }

        prefetchExecutor.shutdownNow();
        if (!prefetchExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
            log.warn("Prefetch executor did not terminate within 5s of shutdown");
        }
    }

    @EventListener
    public void onLocalWorkAvailable(LocalWorkAvailableEvent event) {
        workSignal.release();
    }

    public void handleHeartbeat(HeartbeatResponse response) {
        List<String> sourceUrls = response == null || response.jobNodeUrls() == null
                ? List.of()
                : List.copyOf(response.jobNodeUrls());

        if (sourcePollingQueue.refresh(sourceUrls, workerStatusTracker.currentSourceNode())) {
            log.info("Active job source URLs updated: {}", sourceUrls);
        }

        if (!sourceUrls.isEmpty()) {
            workSignal.release();
        }
    }

    /**
     * Clears source URLs learned from registry heartbeats when this node no longer trusts
     * its registry state, such as after a failed registration attempt.
     */
    public void clearPendingHeartbeatSources() {
        sourcePollingQueue.clear();
    }

    public WorkerStatus status() {
        return workerStatusTracker.snapshot();
    }

    /**
     * Toggles worker mode from the UI or tray; enabling releases the worker loop so
     * already-known local or source-node work can start immediately.
     */
    public void setWorkerEnabled(boolean enabled) {
        workerStatusTracker.setEnabled(enabled);
        log.info("Worker mode changed: enabled={}", enabled);
        if (enabled) {
            workSignal.release();
        }
    }

    /**
     * Drains all work that is currently safe to run, then emits a timing summary.
     *
     * <p>Local jobs take priority because this node owns their source file and must keep
     * progressing them before helping other source nodes. If there is no local job, the
     * worker uses source URLs advertised through registry heartbeats to claim work from
     * other nodes.</p>
     */
    void drainAvailableWork() {
        PhaseStats stats = new PhaseStats();
        try {
            drainLoop(stats);
        } finally {
            if (stats.hasData()) {
                metricsCollector.recordDrainComplete(stats);
            }
        }
    }

    private void drainLoop(PhaseStats stats) {
        while (!Thread.currentThread().isInterrupted()) {
            if (!workerStatusTracker.isEnabled()) {
                return;
            }

            if (jobService.hasRunningJob()) {
                if (executeLocalTasksIfAvailable(stats)) {
                    continue;
                }
                return;
            }

            if (sourcePollingQueue.hasQueuedSources()) {
                pullAndExecuteWorkerTask(stats);
                continue;
            }

            return;
        }
    }

    private boolean executeLocalTasksIfAvailable(PhaseStats stats) {
        boolean executedTask = false;
        while (jobService.hasRunningJob()) {
            var task = taskAssignmentService.assignNextLocalTask(workerId);
            if (task.isEmpty()) {
                return executedTask;
            }

            executeAndCompleteLocalTask(task.get(), stats);
            executedTask = true;
        }
        return executedTask;
    }

    /**
     * Claims and executes tasks from source nodes until this node gets local work or the
     * advertised sources have no more work available.
     *
     * <p>Pipelined: while the current chunk executes, the next chunk's claim+download is
     * already running on {@link #prefetchExecutor}. This overlaps network I/O (the
     * dominant cost — see [benchmark] claim+download vs execute timings) with DuckDB
     * execution so the worker is never idle waiting on the wire between chunks.</p>
     */
    private void pullAndExecuteWorkerTask(PhaseStats stats) {
        CompletableFuture<PrefetchedChunk> prefetch = null;
        try {
            while (!jobService.hasRunningJob()) {
                String sourceUrl;
                WorkerTaskAssignment task;

                if (prefetch != null) {
                    PrefetchedChunk prefetched = prefetch.join();
                    prefetch = null;
                    if (prefetched.task().isEmpty()) {
                        continue;
                    }
                    sourceUrl = prefetched.sourceUrl();
                    task = prefetched.task().get();
                } else {
                    sourceUrl = sourcePollingQueue.poll();
                    if (sourceUrl == null) {
                        return;
                    }
                    if (!sourcePollingQueue.isAdvertisedSource(sourceUrl)) {
                        continue;
                    }

                    var claimed = claimTaskService.claimAndDownloadChunk(sourceUrl);
                    if (claimed.isEmpty()) {
                        continue;
                    }
                    task = claimed.get();
                }

                recordRemoteTransferMetrics(task, stats);

                // Start downloading the next chunk now, concurrently with executing this one.
                if (!jobService.hasRunningJob() && sourcePollingQueue.isAdvertisedSource(sourceUrl)) {
                    prefetch = startPrefetch(sourceUrl);
                }

                executeAndReport(sourceUrl, task, stats);

                // The prefetch claim already tells us whether the source has more work for
                // us, so an explicit requeue here would just trigger a redundant claim.
                if (prefetch == null) {
                    requeueSourceIfStillAvailable(sourceUrl);
                }
            }
        } finally {
            // A pending prefetch has already claimed a chunk from the source — finishing it
            // (rather than discarding it) avoids leaking the downloaded file and avoids
            // stalling that chunk on the source's assignment timeout until it is requeued.
            drainPendingPrefetch(prefetch, stats);
        }
    }

    private CompletableFuture<PrefetchedChunk> startPrefetch(String sourceUrl) {
        return CompletableFuture.supplyAsync(
                () -> new PrefetchedChunk(sourceUrl, claimTaskService.claimAndDownloadChunk(sourceUrl)),
                prefetchExecutor);
    }

    private void drainPendingPrefetch(CompletableFuture<PrefetchedChunk> prefetch, PhaseStats stats) {
        if (prefetch == null) {
            return;
        }

        PrefetchedChunk prefetched = prefetch.join();
        prefetched.task().ifPresent(task -> {
            recordRemoteTransferMetrics(task, stats);
            executeAndReport(prefetched.sourceUrl(), task, stats);
        });
    }

    private record PrefetchedChunk(String sourceUrl, Optional<WorkerTaskAssignment> task) {
    }

    /**
     * Waits for signals instead of polling continuously. Heartbeats and local job events
     * release the semaphore, then the worker drains everything available before sleeping again.
     */
    private void workerLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                workSignal.acquire();
                workSignal.drainPermits();
                if (!workerStatusTracker.isEnabled()) {
                    continue;
                }
                drainAvailableWork();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                workerStatusTracker.markError(e.getMessage());
                log.error("Worker loop failed while processing available work", e);
            }
        }
    }

    private void requeueSourceIfStillAvailable(String sourceUrl) {
        if (jobService.hasRunningJob()) {
            return;
        }

        sourcePollingQueue.requeueIfAdvertisedSource(sourceUrl);
    }

    private void recordRemoteTransferMetrics(WorkerTaskAssignment task, PhaseStats stats) {
        log.info("[benchmark] remote transfer detail task={} claimResponse={}ms metadataDecode={}ms "
                        + "tempCreate={}ms chunkCopy={}ms download={}ms bytes={}MB wireBytes={}MB",
                shortId(task.taskId()),
                task.claimResponseNanos() / 1_000_000,
                task.metadataDecodeNanos() / 1_000_000,
                task.remoteTempCreateNanos() / 1_000_000,
                task.remoteChunkCopyNanos() / 1_000_000,
                task.downloadNanos() / 1_000_000,
                task.downloadedBytes() / 1024 / 1024,
                task.wireBytes() / 1024 / 1024);
        metricsCollector.recordTaskPhase(task.taskId(), "poll", task.pollNanos(), false);
        metricsCollector.recordTaskPhase(task.taskId(), "claim-response", task.claimResponseNanos(), false);
        metricsCollector.recordTaskPhase(task.taskId(), "metadata-decode", task.metadataDecodeNanos(), false);
        metricsCollector.recordTaskPhase(task.taskId(), "remote-temp-create", task.remoteTempCreateNanos(), false);
        metricsCollector.recordTaskPhase(task.taskId(), "remote-chunk-copy", task.remoteChunkCopyNanos(), false);
        metricsCollector.recordTaskPhase(task.taskId(), "remote-wire-copy", task.remoteChunkCopyNanos(), false);
        metricsCollector.recordTaskPhase(task.taskId(), "download", task.downloadNanos(), false);
        metricsCollector.recordTaskBytes(task.taskId(), "remote-chunk-copy", task.downloadedBytes(), false);
        metricsCollector.recordTaskBytes(task.taskId(), "remote-wire-copy", task.wireBytes(), false);
        metricsCollector.recordTaskBytes(task.taskId(), "download", task.downloadedBytes(), false);
        stats.recordPhase("poll", task.pollNanos());
        stats.recordPhase("claim-response", task.claimResponseNanos());
        stats.recordPhase("metadata-decode", task.metadataDecodeNanos());
        stats.recordPhase("remote-temp-create", task.remoteTempCreateNanos());
        stats.recordPhase("remote-chunk-copy", task.remoteChunkCopyNanos());
        stats.recordPhase("remote-wire-copy", task.remoteChunkCopyNanos());
        stats.recordPhase("download", task.downloadNanos());
        stats.recordBytes("remote-chunk-copy", task.downloadedBytes());
        stats.recordBytes("remote-wire-copy", task.wireBytes());
        stats.recordBytes("download", task.downloadedBytes());
    }

    private void executeAndReport(String sourceUrl, WorkerTaskAssignment task, PhaseStats stats) {
        workerStatusTracker.startTask(task.taskId(), sourceUrl);
        try {
            long t0 = System.nanoTime();
            QueryResult result = taskExecutionService.executeRemote(task, stats);
            long executeNanos = System.nanoTime() - t0;

            metricsCollector.recordTaskPhase(task.taskId(), "execute", executeNanos, false);
            stats.recordPhase("execute", executeNanos);

            long enqueueStart = System.nanoTime();
            remoteResultReporter.execute(() -> reportRemoteResult(sourceUrl, task, result));
            long enqueueNanos = System.nanoTime() - enqueueStart;

            metricsCollector.recordTaskPhase(task.taskId(), "report-enqueue", enqueueNanos, false);
            stats.recordPhase("report-enqueue", enqueueNanos);
            stats.recordTask(false);
        } finally {
            workerStatusTracker.finishTask();
        }
    }

    private void reportRemoteResult(String sourceUrl, WorkerTaskAssignment task, QueryResult result) {
        try {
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
        } finally {
            taskExecutionService.cleanupRemoteTaskFile(task);
        }
    }

    private void executeAndCompleteLocalTask(LocalTaskAssignment task, PhaseStats stats) {
        workerStatusTracker.startTask(task.taskId(), "local");
        try {
            long t0 = System.nanoTime();
            QueryResult result = taskExecutionService.executeLocal(task, stats);
            long executeNanos = System.nanoTime() - t0;

            metricsCollector.recordTaskPhase(task.taskId(), "execute", executeNanos, true);
            stats.recordPhase("execute", executeNanos);
            stats.recordTask(true);

            long resultStart = System.nanoTime();
            if (taskAssignmentService.recordTaskResult(task.taskId(), workerId, result)) {
                long resultNanos = System.nanoTime() - resultStart;
                metricsCollector.recordTaskPhase(task.taskId(), "result-enqueue", resultNanos, true);
                stats.recordPhase("result-enqueue", resultNanos);
                workerStatusTracker.markTaskCompleted(task.taskId());
                log.info("Local task {} finished and result was recorded", shortId(task.taskId()));
            } else {
                long resultNanos = System.nanoTime() - resultStart;
                metricsCollector.recordTaskPhase(task.taskId(), "result-enqueue", resultNanos, true);
                stats.recordPhase("result-enqueue", resultNanos);
                log.warn("Local task {} finished but the source assignment was no longer valid",
                        shortId(task.taskId()));
            }
        } finally {
            workerStatusTracker.finishTask();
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

}
