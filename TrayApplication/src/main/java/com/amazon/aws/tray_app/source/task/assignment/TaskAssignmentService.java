package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobStatus;
import com.amazon.aws.tray_app.source.task.dto.AssignedTaskChunk;
import com.amazon.aws.tray_app.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.model.Task;
import com.amazon.aws.tray_app.source.task.reservation.TaskReservation;
import com.amazon.aws.tray_app.source.task.reservation.TaskReservationStore;
import com.amazon.aws.tray_app.source.task.result.ResultMergeService;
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
 * Coordinates task reservation, worker ownership checks, timeout retries, and
 * result recording for the active source job.
 */
@Service
public class TaskAssignmentService {

    private static final Logger log = LoggerFactory.getLogger(TaskAssignmentService.class);

    private final TaskReservationStore reservationStore = new TaskReservationStore();
    private final ResultMergeService resultMergeService;
    private final ApplicationEventPublisher eventPublisher;
    private final Duration taskTimeout;

    public TaskAssignmentService(ResultMergeService resultMergeService,
                                 ApplicationEventPublisher eventPublisher,
                                 @Value("${source.task.assignment.timeout}") Duration taskTimeout) {
        this.resultMergeService = resultMergeService;
        this.eventPublisher = eventPublisher;
        this.taskTimeout = taskTimeout;
    }

    public synchronized void start(Job job) {
        reservationStore.start(job);
        resultMergeService.start();
        log.info("Started task assignment for job {} with {} task(s)",
                shortId(job.jobId()), job.tasks().size());
    }

    public synchronized Optional<LocalTaskAssignment> assignNextLocalTask(UUID workerId) {
        return reserveNextTask(workerId)
                .map(taskReservation -> toLocalAssignment(taskReservation.job(), taskReservation.task()));
    }

    public synchronized Optional<TaskAssignmentResponse> assignNextRemoteTask(UUID workerId) {
        return reserveNextTask(workerId)
                .map(taskReservation -> toRemoteAssignment(taskReservation.job(), taskReservation.task()));
    }

    public synchronized Optional<AssignedTaskChunk> assignedTaskChunk(UUID taskId, UUID workerId) {
        Optional<Job> activeJob = reservationStore.activeJob();
        if (activeJob.isEmpty()) {
            log.warn("Chunk request for task {} from worker {} rejected: no active job",
                    shortId(taskId), shortId(workerId));
            return Optional.empty();
        }

        Task task = reservationStore.assignedTask(taskId).orElse(null);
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
        Task task = reservationStore.assignedTask(taskId).orElse(null);
        if (task == null || !workerId.equals(task.assignedWorkerId())) {
            log.warn("Release rejected for task {} from worker {}; assignedWorker={}",
                    shortId(taskId), shortId(workerId), task == null ? "none" : shortId(task.assignedWorkerId()));
            return Optional.empty();
        }

        return reservationStore.releaseAssignedTask(taskId, workerId);
    }

    public synchronized boolean recordTaskResult(UUID taskId, UUID workerId, QueryResult result) {
        return releaseAssignedTask(taskId, workerId)
                .map(task -> {
                    try {
                        resultMergeService.addPartialResult(taskId, result);
                        task.markCompleted();
                        completeJobIfDone();
                    } catch (RuntimeException e) {
                        Optional<Job> activeJob = reservationStore.activeJob();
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
        List<Task> requeuedTasks = reservationStore.requeueTasksAssignedBefore(assignedBefore);
        for (Task task : requeuedTasks) {
            log.warn("Requeued timed-out task {} assigned before {}", shortId(task.taskId()), assignedBefore);
        }
        return requeuedTasks.size();
    }

    private Optional<TaskReservation> reserveNextTask(UUID workerId) {
        if (reservationStore.activeJob()
                .map(job -> job.status() != JobStatus.RUNNING)
                .orElse(false)) {
            return Optional.empty();
        }

        return reservationStore.reserveNextTask(workerId, Instant.now());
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
        Optional<Job> job = reservationStore.activeJob();
        if (job.isPresent()
                && !job.get().tasks().isEmpty()
                && resultMergeService.partialResultCount() == job.get().tasks().size()) {
            try {
                log.info("All {} partial result(s) received for job {}; starting merge",
                        job.get().tasks().size(), shortId(job.get().jobId()));
                resultMergeService.merge(job.get().combineSql());
                job.get().markCompleted();
                log.info("Job {} marked completed after merge", shortId(job.get().jobId()));
            } catch (RuntimeException e) {
                log.warn("Merge failed for job {}: {}", shortId(job.get().jobId()), e.getMessage());
                job.get().markFailed();
                throw e;
            }
        }
    }

    private String shortId(UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
    }

}
