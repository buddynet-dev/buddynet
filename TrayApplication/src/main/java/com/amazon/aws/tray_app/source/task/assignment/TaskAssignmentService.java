package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobStatus;
import com.amazon.aws.tray_app.source.task.dto.AssignedTaskChunk;
import com.amazon.aws.tray_app.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.model.Task;
import com.amazon.aws.tray_app.source.task.reservation.AssignedTask;
import com.amazon.aws.tray_app.source.task.reservation.InMemoryTaskQueue;
import com.amazon.aws.tray_app.worker.event.LocalWorkAvailableEvent;
import com.amazon.aws.tray_app.worker.result.QueryResult;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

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
public class TaskAssignmentService implements TaskCompletionContext {

    private static final Logger log = LoggerFactory.getLogger(TaskAssignmentService.class);

    private final InMemoryTaskQueue taskQueue = new InMemoryTaskQueue();
    private final TaskResultRecorder taskResultRecorder;
    private final ApplicationEventPublisher eventPublisher;
    private final Duration taskTimeout;

    private boolean mergeSubmitted;

    public TaskAssignmentService(TaskResultRecorder taskResultRecorder,
                                 ApplicationEventPublisher eventPublisher,
                                 @Value("${source.task.assignment.timeout}") Duration taskTimeout) {
        this.taskResultRecorder = taskResultRecorder;
        this.eventPublisher = eventPublisher;
        this.taskTimeout = taskTimeout;
    }

    public synchronized void start(Job job) {
        taskQueue.start(job);
        taskResultRecorder.start();
        mergeSubmitted = false;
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
        Optional<Job> activeJob = taskQueue.activeJob();
        if (activeJob.isEmpty()) {
            return false;
        }

        return releaseAssignedTask(taskId, workerId)
                .map(task -> {
                    UUID jobId = activeJob.get().jobId();
                    taskResultRecorder.recordAsync(new PendingTaskResult(jobId, task, workerId, result), this);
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

    @Override
    public synchronized boolean isActiveJob(UUID jobId) {
        return taskQueue.activeJob()
                .map(job -> jobId.equals(job.jobId()))
                .orElse(false);
    }

    @Override
    public synchronized Optional<Job> markMergeSubmittedIfComplete(UUID jobId, int partialResultCount) {
        Optional<Job> job = taskQueue.activeJob();
        if (job.isEmpty()
                || !jobId.equals(job.get().jobId())
                || job.get().tasks().isEmpty()
                || job.get().status() != JobStatus.RUNNING
                || mergeSubmitted
                || partialResultCount != job.get().tasks().size()) {
            return Optional.empty();
        }

        mergeSubmitted = true;
        return job;
    }

    @Override
    public synchronized void markActiveJobFailed(UUID jobId, String reason, RuntimeException e) {
        Optional<Job> activeJob = taskQueue.activeJob();
        if (activeJob.isPresent() && jobId.equals(activeJob.get().jobId())) {
            log.warn("Marking job {} failed because {}: {}",
                    shortId(jobId), reason, e.getMessage());
            activeJob.get().markFailed();
        }
    }

    private String shortId(UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
    }

}
