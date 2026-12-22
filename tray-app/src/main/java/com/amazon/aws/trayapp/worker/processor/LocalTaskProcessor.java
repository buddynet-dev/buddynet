package com.amazon.aws.trayapp.worker.processor;

import com.amazon.aws.trayapp.instrumentation.PhaseStats;
import com.amazon.aws.trayapp.instrumentation.TaskMetricsCollector;
import com.amazon.aws.trayapp.registration.client.NodeIdentityService;
import com.amazon.aws.trayapp.source.chunking.boundary.ChunkLineNumbers;
import com.amazon.aws.trayapp.source.job.JobService;
import com.amazon.aws.trayapp.source.query.dto.ResultTransportFormat;
import com.amazon.aws.trayapp.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.trayapp.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.trayapp.worker.execution.TaskExecutionService;
import com.amazon.aws.trayapp.worker.result.QueryResult;
import com.amazon.aws.trayapp.worker.result.QueryResultArtifact;
import com.amazon.aws.trayapp.worker.status.WorkerStatusTracker;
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
        while (!Thread.currentThread().isInterrupted() && jobService.hasRunningJob()) {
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
        if (Thread.currentThread().isInterrupted()) {
            log.info("Local task {} was assigned as shutdown started; skipping execution",
                    shortId(task.taskId()));
            return;
        }

        workerStatusTracker.startTask(task.taskId(), "local");
        try {
            if (task.executionPlan().resultTransportFormat()
                    == ResultTransportFormat.ARROW_IPC_STREAM) {
                executeAndCompleteArrow(task, stats);
            } else {
                executeAndCompleteJson(task, stats);
            }
        } catch (RuntimeException e) {
            log.warn("Local task {} failed: {}", shortId(task.taskId()), e.getMessage());
            String error = e.getMessage() == null ? e.toString() : e.getMessage();
            taskAssignmentService.failLocalTask(
                    task.jobId(),
                    task.taskId(),
                    ChunkLineNumbers.toFileLines(error, task.sourceFile(), task.chunkBoundary()));
        } finally {
            workerStatusTracker.finishTask();
        }
    }

    private void executeAndCompleteJson(LocalTaskAssignment task, PhaseStats stats) {
        long executeStart = System.nanoTime();
        QueryResult result = taskExecutionService.executeLocal(task, stats);
        long executeNanos = System.nanoTime() - executeStart;

        recordExecution(task, stats, executeNanos);

        if (Thread.currentThread().isInterrupted()) {
            log.info("Local task {} finished after shutdown started; skipping result recording",
                    shortId(task.taskId()));
            return;
        }

        long resultStart = System.nanoTime();
        boolean accepted = taskAssignmentService.recordTaskResult(task.taskId(), workerId, result);
        recordResultEnqueue(task, stats, resultStart);

        logCompletionOutcome(task, accepted, ResultTransportFormat.QUERY_RESULT_JSON);
    }

    private void executeAndCompleteArrow(LocalTaskAssignment task, PhaseStats stats) {
        QueryResultArtifact artifact = null;
        try {
            long executeStart = System.nanoTime();
            artifact = taskExecutionService.executeLocalArrow(task, stats);
            long executeNanos = System.nanoTime() - executeStart;

            recordExecution(task, stats, executeNanos);

            if (Thread.currentThread().isInterrupted()) {
                log.info("Local task {} produced Arrow result after shutdown started; deleting artifact",
                        shortId(task.taskId()));
                closeRejectedArtifact(artifact);
                artifact = null;
                return;
            }

            long resultStart = System.nanoTime();
            boolean accepted = taskAssignmentService.recordTaskArtifact(
                    task.taskId(),
                    workerId,
                    artifact);
            recordResultEnqueue(task, stats, resultStart);

            if (accepted) {
                artifact = null;
            } else {
                closeRejectedArtifact(artifact);
            }
            logCompletionOutcome(task, accepted, ResultTransportFormat.ARROW_IPC_STREAM);
        } catch (RuntimeException e) {
            closeRejectedArtifact(artifact);
            throw e;
        }
    }

    private void recordExecution(LocalTaskAssignment task, PhaseStats stats, long executeNanos) {
        metricsCollector.recordTaskPhase(task.taskId(), "execute", executeNanos, true);
        stats.recordPhase("execute", executeNanos);
        stats.recordTask(true);
    }

    private void recordResultEnqueue(LocalTaskAssignment task, PhaseStats stats, long resultStart) {
        long resultNanos = System.nanoTime() - resultStart;
        metricsCollector.recordTaskPhase(task.taskId(), "result-enqueue", resultNanos, true);
        stats.recordPhase("result-enqueue", resultNanos);
    }

    private void logCompletionOutcome(LocalTaskAssignment task,
                                      boolean accepted,
                                      ResultTransportFormat format) {
        if (accepted) {
            workerStatusTracker.markTaskCompleted(task.taskId());
            log.info("Local task {} finished with {} and result was recorded",
                    shortId(task.taskId()), format);
        } else {
            log.warn("Local task {} finished with {} but the source assignment was no longer valid",
                    shortId(task.taskId()), format);
        }
    }

    private void closeRejectedArtifact(QueryResultArtifact artifact) {
        if (artifact == null) {
            return;
        }
        try {
            artifact.close();
        } catch (java.io.IOException e) {
            log.warn("Failed to delete rejected local Arrow artifact {}: {}",
                    artifact.path(), e.getMessage());
        }
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }
}
