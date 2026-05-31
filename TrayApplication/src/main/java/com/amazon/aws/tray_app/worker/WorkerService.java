package com.amazon.aws.tray_app.worker;

import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.registration.dto.HeartbeatResponse;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.source.task.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.TaskAssignmentService;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Coordinates worker-side task claiming, execution, and result reporting.
 */
@Service
public class WorkerService implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(WorkerService.class);

    private final Queue<String> currentSourceUrls = new ArrayDeque<>();
    private final AtomicReference<List<String>> nextSourceUrls = new AtomicReference<>(List.of());
    private final Semaphore workSignal = new Semaphore(0);
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final AtomicReference<String> state = new AtomicReference<>("IDLE");
    private final AtomicReference<UUID> currentTaskId = new AtomicReference<>();
    private final AtomicReference<String> currentSourceNode = new AtomicReference<>();
    private final AtomicReference<UUID> lastCompletedTaskId = new AtomicReference<>();
    private final AtomicReference<String> lastError = new AtomicReference<>();
    private final ClaimTaskService claimTaskService;
    private final TaskExecutionService taskExecutionService;
    private final TaskAssignmentService taskAssignmentService;
    private final JobService jobService;
    private final UUID workerId;

    private Thread workerThread;

    @Autowired
    public WorkerService(ClaimTaskService claimTaskService,
                         TaskExecutionService taskExecutionService,
                         TaskAssignmentService taskAssignmentService,
                         JobService jobService,
                         NodeIdentityService nodeIdentityService) {
        this(claimTaskService, taskExecutionService, taskAssignmentService, jobService, nodeIdentityService.getNodeId());
    }

    WorkerService(ClaimTaskService claimTaskService,
                  TaskExecutionService taskExecutionService,
                  TaskAssignmentService taskAssignmentService,
                  JobService jobService,
                  UUID workerId) {
        this.claimTaskService = claimTaskService;
        this.taskExecutionService = taskExecutionService;
        this.taskAssignmentService = taskAssignmentService;
        this.jobService = jobService;
        this.workerId = workerId;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        workerThread = new Thread(this::workerLoop, "worker-execution");
        workerThread.setDaemon(true);
        workerThread.start();
    }

    @Override
    public void destroy() throws InterruptedException {
        if (workerThread == null) {
            return;
        }

        workerThread.interrupt();
        workerThread.join(5000);
    }

    @EventListener
    public void onLocalWorkAvailable(LocalWorkAvailableEvent event) {
        workSignal.release();
    }

    public void handleHeartbeat(HeartbeatResponse response) {
        if (response == null || response.jobNodeUrls() == null || response.jobNodeUrls().isEmpty()) {
            nextSourceUrls.set(List.of());
            return;
        }

        nextSourceUrls.set(List.copyOf(response.jobNodeUrls()));
        workSignal.release();
    }

    public void clearPendingHeartbeatSources() {
        nextSourceUrls.set(List.of());
    }

    public WorkerStatus status() {
        return new WorkerStatus(
                enabled.get(),
                state.get(),
                currentTaskId.get(),
                currentSourceNode.get(),
                lastCompletedTaskId.get(),
                lastError.get()
        );
    }

    public void setEnabled(boolean enabled) {
        this.enabled.set(enabled);
        if (enabled) {
            workSignal.release();
        } else if (!isRunningTask()) {
            state.set("IDLE");
        }
    }

    void drainAvailableWork() {
        while (!Thread.currentThread().isInterrupted()) {
            if (!enabled.get()) {
                return;
            }

            if (jobService.hasRunningJob()) {
                if (executeLocalTasksIfAvailable()) {
                    continue;
                }
                return;
            }

            if (loadNextRemoteSourcesIfNeeded()) {
                pullAndExecuteRemoteTask();
                continue;
            }

            return;
        }
    }

    private boolean executeLocalTasksIfAvailable() {
        boolean executedTask = false;
        while (jobService.hasRunningJob()) {
            var task = taskAssignmentService.assignNextTask(workerId);
            if (task.isEmpty()) {
                return executedTask;
            }

            executeAndCompleteLocalTask(task.get());
            executedTask = true;
        }
        return executedTask;
    }

    private void pullAndExecuteRemoteTask() {
        while (!currentSourceUrls.isEmpty()) {
            if (jobService.hasRunningJob()) {
                return;
            }

            String sourceUrl = currentSourceUrls.poll();
            while (!jobService.hasRunningJob()) {
                var task = claimTaskService.claimTask(sourceUrl);
                if (task.isEmpty()) {
                    break;
                }

                executeAndReport(sourceUrl, task.get());
            }
        }
    }

    private void workerLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                workSignal.acquire();
                workSignal.drainPermits();
                if (!enabled.get()) {
                    continue;
                }
                drainAvailableWork();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                state.set("ERROR");
                lastError.set(e.getMessage());
                log.error("Worker loop failed while processing available work", e);
            }
        }
    }

    private boolean loadNextRemoteSourcesIfNeeded() {
        if (!currentSourceUrls.isEmpty()) {
            return true;
        }

        List<String> sourceUrls = nextSourceUrls.getAndSet(List.of());
        if (sourceUrls.isEmpty()) {
            return false;
        }

        List<String> shuffledSources = new ArrayList<>(sourceUrls);
        Collections.shuffle(shuffledSources);
        currentSourceUrls.addAll(shuffledSources);
        return true;
    }

    private void executeAndReport(String sourceUrl, TaskAssignmentResponse task) {
        startTask(task, sourceUrl);
        try {
            QueryResult result = taskExecutionService.execute(task);
            claimTaskService.reportTaskCompleted(sourceUrl, task, result);
            lastCompletedTaskId.set(task.taskId());
        } finally {
            finishTask();
        }
    }

    private void executeAndCompleteLocalTask(TaskAssignmentResponse task) {
        startTask(task, "local");
        try {
            QueryResult result = taskExecutionService.execute(task);
            taskAssignmentService.recordTaskResult(task.taskId(), workerId, result);
            lastCompletedTaskId.set(task.taskId());
        } finally {
            finishTask();
        }
    }

    private void startTask(TaskAssignmentResponse task, String sourceNode) {
        state.set("RUNNING");
        currentTaskId.set(task.taskId());
        currentSourceNode.set(sourceNode);
        lastError.set(null);
    }

    private void finishTask() {
        currentTaskId.set(null);
        currentSourceNode.set(null);
        state.set("IDLE");
    }

    private boolean isRunningTask() {
        return currentTaskId.get() != null;
    }

}
