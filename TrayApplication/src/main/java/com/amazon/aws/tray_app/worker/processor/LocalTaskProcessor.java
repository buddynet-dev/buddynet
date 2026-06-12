package com.amazon.aws.tray_app.worker.processor;

import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.tray_app.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.tray_app.worker.execution.TaskExecutionService;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.worker.status.WorkerStatusTracker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Executes tasks owned by the local source job and records their results
 * directly with the source-side assignment service.
 */
@Component
public class LocalTaskProcessor {

    private static final Logger log = LoggerFactory.getLogger(LocalTaskProcessor.class);

    private final TaskExecutionService taskExecutionService;
    private final TaskAssignmentService taskAssignmentService;
    private final JobService jobService;
    private final WorkerStatusTracker workerStatusTracker;
    private final TaskMetricsCollector metricsCollector;
    private final UUID workerId;

    public LocalTaskProcessor(TaskExecutionService taskExecutionService,
                              TaskAssignmentService taskAssignmentService,
                              JobService jobService,
                              WorkerStatusTracker workerStatusTracker,
                              TaskMetricsCollector metricsCollector,
                              NodeIdentityService nodeIdentityService) {
        this.taskExecutionService = taskExecutionService;
        this.taskAssignmentService = taskAssignmentService;
        this.jobService = jobService;
        this.workerStatusTracker = workerStatusTracker;
        this.metricsCollector = metricsCollector;
        this.workerId = nodeIdentityService.getNodeId();
    }

    /**
     * Drains currently assignable tasks from the active local job.
     *
     * @return whether at least one task was executed
     */
    public boolean drainAvailableTasks(PhaseStats stats) {
        boolean executedTask = false;
        while (jobService.hasRunningJob()) {
            var task = taskAssignmentService.assignNextLocalTask(workerId);
            if (task.isEmpty()) {
                return executedTask;
            }

            executeAndComplete(task.get(), stats);
            executedTask = true;
        }
        return executedTask;
    }

    private void executeAndComplete(LocalTaskAssignment task, PhaseStats stats) {
        workerStatusTracker.startTask(task.taskId(), "local");
        try {
            long executeStart = System.nanoTime();
            QueryResult result = taskExecutionService.executeLocal(task, stats);
            long executeNanos = System.nanoTime() - executeStart;

            metricsCollector.recordTaskPhase(task.taskId(), "execute", executeNanos, true);
            stats.recordPhase("execute", executeNanos);
            stats.recordTask(true);

            long resultStart = System.nanoTime();
            boolean accepted = taskAssignmentService.recordTaskResult(task.taskId(), workerId, result);
            long resultNanos = System.nanoTime() - resultStart;
            metricsCollector.recordTaskPhase(task.taskId(), "result-enqueue", resultNanos, true);
            stats.recordPhase("result-enqueue", resultNanos);

            if (accepted) {
                workerStatusTracker.markTaskCompleted(task.taskId());
                log.info("Local task {} finished and result was recorded", shortId(task.taskId()));
            } else {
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
}
