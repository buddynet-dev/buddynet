package com.amazon.aws.trayapp.worker;

import com.amazon.aws.trayapp.instrumentation.PhaseStats;
import com.amazon.aws.trayapp.instrumentation.TaskMetricsCollector;
import com.amazon.aws.trayapp.registration.client.LocalNodeEndpoint;
import com.amazon.aws.trayapp.registration.client.NodeIdentityService;
import com.amazon.aws.trayapp.registration.dto.HeartbeatResponse;
import com.amazon.aws.trayapp.source.job.JobService;
import com.amazon.aws.trayapp.worker.discovery.SourcePollingQueue;
import com.amazon.aws.trayapp.worker.event.LocalWorkAvailableEvent;
import com.amazon.aws.trayapp.worker.processor.LocalTaskProcessor;
import com.amazon.aws.trayapp.worker.processor.RemoteTaskProcessor;
import com.amazon.aws.trayapp.worker.status.WorkerStatus;
import com.amazon.aws.trayapp.worker.status.WorkerStatusTracker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owns the worker loop and chooses whether local or remote work should run.
 *
 * <p>Task execution details are delegated to {@link LocalTaskProcessor} and
 * {@link RemoteTaskProcessor}. This class is responsible only for lifecycle,
 * wake-up signals, advertised source state, worker enablement, and local-work
 * priority.</p>
 */
@Service
public class WorkerService implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(WorkerService.class);
    private static final Duration SHUTDOWN_TIMEOUT = Duration.ofSeconds(5);

    private final SourcePollingQueue sourcePollingQueue = new SourcePollingQueue();
    private final Semaphore workSignal = new Semaphore(0);
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private final LocalTaskProcessor localTaskProcessor;
    private final RemoteTaskProcessor remoteTaskProcessor;
    private final JobService jobService;
    private final WorkerStatusTracker workerStatusTracker;
    private final TaskMetricsCollector metricsCollector;
    private final UUID workerId;
    private final LocalNodeEndpoint localNodeEndpoint;

    private Thread workerThread;

    public WorkerService(LocalTaskProcessor localTaskProcessor,
                         RemoteTaskProcessor remoteTaskProcessor,
                         JobService jobService,
                         WorkerStatusTracker workerStatusTracker,
                         NodeIdentityService nodeIdentityService,
                         LocalNodeEndpoint localNodeEndpoint,
                         TaskMetricsCollector metricsCollector) {
        this.localTaskProcessor = localTaskProcessor;
        this.remoteTaskProcessor = remoteTaskProcessor;
        this.jobService = jobService;
        this.workerStatusTracker = workerStatusTracker;
        this.workerId = nodeIdentityService.getNodeId();
        this.localNodeEndpoint = localNodeEndpoint;
        this.metricsCollector = metricsCollector;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (stopping.get()) {
            return;
        }

        workerThread = new Thread(this::workerLoop, "worker-execution");
        workerThread.setDaemon(true);
        workerThread.start();
        log.info("Worker execution thread started for worker {}", shortId(workerId));
    }

    @Override
    public void destroy() throws InterruptedException {
        stopAndAwait(SHUTDOWN_TIMEOUT);
    }

    public boolean stopAndAwait(Duration timeout) throws InterruptedException {
        stopping.set(true);
        workerStatusTracker.setEnabled(false);
        sourcePollingQueue.clear();
        workSignal.release();

        if (workerThread == null) {
            return true;
        }

        workerThread.interrupt();
        workerThread.join(Math.max(1, timeout.toMillis()));

        boolean stopped = !workerThread.isAlive();
        if (!stopped) {
            log.warn("Worker execution thread did not stop within {}ms", timeout.toMillis());
        }
        return stopped;
    }

    @EventListener
    public void onLocalWorkAvailable(LocalWorkAvailableEvent event) {
        if (stopping.get()) {
            return;
        }
        workSignal.release();
    }

    public void handleHeartbeat(HeartbeatResponse response) {
        if (stopping.get()) {
            return;
        }

        if (response == null) {
            retainKnownHeartbeatSources();
            return;
        }

        List<String> advertisedSourceUrls = response.jobNodeUrls() == null
                ? List.of()
                : List.copyOf(response.jobNodeUrls());
        String localSourceUrl = normalizeSourceUrl(localNodeEndpoint.baseUrl());
        List<String> sourceUrls = advertisedSourceUrls.stream()
                .map(this::normalizeSourceUrl)
                .filter(sourceUrl -> !sourceUrl.equals(localSourceUrl))
                .distinct()
                .toList();

        if (sourceUrls.size() != advertisedSourceUrls.size()) {
            log.debug("Ignoring local source URL in heartbeat: {}", localSourceUrl);
        }
        if (sourceUrls.isEmpty()) {
            retainKnownHeartbeatSources();
            return;
        }

        if (sourcePollingQueue.merge(
                sourceUrls,
                workerStatusTracker.currentSourceNode())) {
            log.info("Active job source URLs discovered: {}",
                    sourcePollingQueue.advertisedSourceUrls());
        }
        workSignal.release();
    }

    /**
     * Keeps polling the last trusted source set through registry gaps.
     */
    public void retainKnownHeartbeatSources() {
        if (sourcePollingQueue.requeueKnownSources(
                workerStatusTracker.currentSourceNode())) {
            log.debug("Retaining known source URLs through heartbeat gap: {}",
                    sourcePollingQueue.advertisedSourceUrls());
        }
        if (sourcePollingQueue.hasQueuedSources()) {
            workSignal.release();
        }
    }

    public WorkerStatus status() {
        return workerStatusTracker.snapshot();
    }

    /**
     * Toggles worker mode and wakes the worker when it is enabled.
     */
    public void setWorkerEnabled(boolean enabled) {
        if (stopping.get() && enabled) {
            log.info("Ignoring worker enable request because shutdown is in progress");
            return;
        }

        workerStatusTracker.setEnabled(enabled);
        log.info("Worker mode changed: enabled={}", enabled);
        if (enabled) {
            workSignal.release();
        }
    }

    /**
     * Drains work that is currently safe to run and emits one timing summary.
     * Local source jobs always take priority over advertised remote work.
     */
    void drainAvailableWork() {
        if (stopping.get()) {
            return;
        }

        PhaseStats stats = new PhaseStats();
        try {
            drainLoop(stats);
        } finally {
            if (stats.hasData()) {
                metricsCollector.recordDrainComplete(stats);
            }
        }
    }

    private boolean canRunWork() {
        return workerStatusTracker.isEnabled() || jobService.hasRunningLocalOnlyJob();
    }

    private void drainLoop(PhaseStats stats) {
        while (!stopping.get() && !Thread.currentThread().isInterrupted()) {
            if (!canRunWork()) {
                return;
            }

            if (jobService.hasRunningJob()) {
                if (localTaskProcessor.drainAvailableTasks(stats)) {
                    continue;
                }
                return;
            }

            if (sourcePollingQueue.hasQueuedSources()) {
                long retryDelayMillis =
                        remoteTaskProcessor.drainAvailableTasks(sourcePollingQueue, stats);
                if (retryDelayMillis > 0) {
                    try {
                        workSignal.tryAcquire(retryDelayMillis, TimeUnit.MILLISECONDS);
                        workSignal.drainPermits();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                continue;
            }

            return;
        }
    }

    /**
     * Waits for heartbeat or local-job signals, then drains all available work
     * before sleeping again.
     */
    private void workerLoop() {
        while (!stopping.get() && !Thread.currentThread().isInterrupted()) {
            try {
                workSignal.acquire();
                workSignal.drainPermits();
                if (!stopping.get() && canRunWork()) {
                    drainAvailableWork();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                workerStatusTracker.markError(e.getMessage());
                log.error("Worker loop failed while processing available work", e);
            }
        }
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

    private String normalizeSourceUrl(String sourceUrl) {
        return sourceUrl.stripTrailing().replaceAll("/+$", "");
    }
}
