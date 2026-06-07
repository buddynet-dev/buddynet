package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.instrumentation.BenchmarkConditions;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.source.benchmark.BaselineBenchmarkService;
import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobStatus;
import com.amazon.aws.tray_app.source.task.dto.AssignedTaskChunk;
import com.amazon.aws.tray_app.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.model.Task;
import com.amazon.aws.tray_app.source.task.reservation.AssignedTask;
import com.amazon.aws.tray_app.source.task.reservation.InMemoryTaskQueue;
import com.amazon.aws.tray_app.source.task.result.ResultMergeService;
import com.amazon.aws.tray_app.worker.event.LocalWorkAvailableEvent;
import com.amazon.aws.tray_app.worker.result.QueryResult;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Coordinates task queue assignment, worker ownership checks, timeout retries,
 * and result recording for the active source job.
 */
@Service
public class TaskAssignmentService {

    private static final Logger log = LoggerFactory.getLogger(TaskAssignmentService.class);

    private final InMemoryTaskQueue taskQueue = new InMemoryTaskQueue();
    private final ResultMergeService resultMergeService;
    private final ApplicationEventPublisher eventPublisher;
    private final TaskMetricsCollector metricsCollector;
    private final BaselineBenchmarkService baselineBenchmarkService;
    private final Duration taskTimeout;

    public TaskAssignmentService(ResultMergeService resultMergeService,
                                 ApplicationEventPublisher eventPublisher,
                                 TaskMetricsCollector metricsCollector,
                                 BaselineBenchmarkService baselineBenchmarkService,
                                 @Value("${source.task.assignment.timeout}") Duration taskTimeout) {
        this.resultMergeService = resultMergeService;
        this.eventPublisher = eventPublisher;
        this.metricsCollector = metricsCollector;
        this.baselineBenchmarkService = baselineBenchmarkService;
        this.taskTimeout = taskTimeout;
    }

    public synchronized void start(Job job) {
        taskQueue.start(job);
        resultMergeService.start();
        log.info("Started task assignment for job {} with {} task(s)",
                shortId(job.jobId()), job.tasks().size());
    }

    public synchronized Optional<LocalTaskAssignment> assignNextLocalTask(UUID workerId) {
        return reserveNextTask(workerId)
                .map(assignedTask -> toLocalAssignment(assignedTask.job(), assignedTask.task()));
    }

    public synchronized Optional<TaskAssignmentResponse> assignNextRemoteTask(UUID workerId) {
        return reserveNextTask(workerId)
                .map(assignedTask -> toRemoteAssignment(assignedTask.job(), assignedTask.task()));
    }

    public synchronized Optional<AssignedTaskChunk> assignedTaskChunk(UUID taskId, UUID workerId) {
        Optional<Job> activeJob = taskQueue.activeJob();
        if (activeJob.isEmpty()) {
            log.warn("Chunk request for task {} from worker {} rejected: no active job",
                    shortId(taskId), shortId(workerId));
            return Optional.empty();
        }

        Task task = taskQueue.assignedTask(taskId).orElse(null);
        if (task == null) {
            log.warn("Chunk request for task {} from worker {} rejected: task is not assigned",
                    shortId(taskId), shortId(workerId));
            return Optional.empty();
        }

        if (!workerId.equals(task.assignedWorkerId())) {
            log.warn("Chunk request for task {} rejected: assigned worker is {}, requester is {}",
                    shortId(taskId), shortId(task.assignedWorkerId()), shortId(workerId));
            return Optional.empty();
        }

        return Optional.of(toAssignedTaskChunk(activeJob.get(), task));
    }

    synchronized Optional<Task> releaseAssignedTask(UUID taskId, UUID workerId) {
        Task task = taskQueue.assignedTask(taskId).orElse(null);
        if (task == null || !workerId.equals(task.assignedWorkerId())) {
            log.warn("Release rejected for task {} from worker {}; assignedWorker={}",
                    shortId(taskId), shortId(workerId), task == null ? "none" : shortId(task.assignedWorkerId()));
            return Optional.empty();
        }

        return taskQueue.releaseAssignedTask(taskId, workerId);
    }

    public synchronized boolean recordTaskResult(UUID taskId, UUID workerId, QueryResult result) {
        return releaseAssignedTask(taskId, workerId)
                .map(task -> {
                    try {
                        resultMergeService.addPartialResult(taskId, result);
                        task.markCompleted();
                        completeJobIfDone();
                    } catch (RuntimeException e) {
                        Optional<Job> activeJob = taskQueue.activeJob();
                        if (activeJob.isPresent()) {
                            log.warn("Marking job {} failed because task {} result could not be recorded: {}",
                                    shortId(activeJob.get().jobId()), shortId(taskId), e.getMessage());
                            activeJob.get().markFailed();
                        }
                        throw e;
                    }
                    return true;
                })
                .orElse(false);
    }

    @Scheduled(fixedDelayString = "${source.task.assignment.retry-delay-ms}")
    public void resetTimedOutTasks() {
        int requeuedTasks = requeueTasksAssignedBefore(Instant.now().minus(taskTimeout));
        if (requeuedTasks > 0) {
            eventPublisher.publishEvent(new LocalWorkAvailableEvent());
        }
    }

    synchronized int requeueTasksAssignedBefore(Instant assignedBefore) {
        List<Task> requeuedTasks = taskQueue.requeueTasksAssignedBefore(assignedBefore);
        for (Task task : requeuedTasks) {
            log.warn("Requeued timed-out task {} assigned before {}", shortId(task.taskId()), assignedBefore);
        }
        return requeuedTasks.size();
    }

    private Optional<AssignedTask> reserveNextTask(UUID workerId) {
        if (taskQueue.activeJob()
                .map(job -> job.status() != JobStatus.RUNNING)
                .orElse(false)) {
            return Optional.empty();
        }

        return taskQueue.reserveNextTask(workerId, Instant.now());
    }

    private LocalTaskAssignment toLocalAssignment(Job job, Task task) {
        return new LocalTaskAssignment(
                task.taskId(),
                job.jobId(),
                job.filePath(),
                job.headerBoundary(),
                task.chunkBoundary(),
                job.schema(),
                task.perChunkSql()
        );
    }

    private TaskAssignmentResponse toRemoteAssignment(Job job, Task task) {
        return new TaskAssignmentResponse(
                task.taskId(),
                job.jobId(),
                task.perChunkSql(),
                job.schema()
        );
    }

    private AssignedTaskChunk toAssignedTaskChunk(Job job, Task task) {
        return new AssignedTaskChunk(
                job.filePath(),
                job.headerBoundary(),
                task.chunkBoundary()
        );
    }

    private void completeJobIfDone() {
        Optional<Job> job = taskQueue.activeJob();
        if (job.isEmpty()
                || job.get().tasks().isEmpty()
                || resultMergeService.partialResultCount() != job.get().tasks().size()) {
            return;
        }

        Job j = job.get();
        log.info("All {} partial result(s) received for job {}; starting merge",
                j.tasks().size(), shortId(j.jobId()));

        long mergeMs;
        try {
            long t0 = System.nanoTime();
            resultMergeService.merge(j.combineSql());
            mergeMs = (System.nanoTime() - t0) / 1_000_000;
            j.markCompleted();
            log.info("Job {} marked completed after merge", shortId(j.jobId()));
        } catch (RuntimeException e) {
            log.warn("Merge failed for job {}: {}", shortId(j.jobId()), e.getMessage());
            j.markFailed();
            throw e;
        }

        long wallMs = Duration.between(j.startedAt(), Instant.now()).toMillis();
        BenchmarkConditions conditions = buildConditions(j);
        metricsCollector.recordJobComplete(conditions, wallMs, mergeMs);

        if (j.tasks().isEmpty()) return;
        long baselineMs = baselineBenchmarkService.runBaselineMs(
                j.filePath(), j.schema(), j.tasks().get(0).perChunkSql());
        if (baselineMs >= 0) {
            metricsCollector.recordBaseline(conditions, wallMs, baselineMs);
        }
    }

    private BenchmarkConditions buildConditions(Job job) {
        long fileSizeBytes = 0;
        try { fileSizeBytes = Files.size(job.filePath()); } catch (IOException ignored) {}
        String query = job.combineSql().length() > 80
                ? job.combineSql().substring(0, 80) + "..."
                : job.combineSql();
        return new BenchmarkConditions(
                job.filePath(), fileSizeBytes, job.chunkSizeBytes(),
                job.tasks().size(), 0, 0, query);
    }

    private String shortId(UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
    }

}
