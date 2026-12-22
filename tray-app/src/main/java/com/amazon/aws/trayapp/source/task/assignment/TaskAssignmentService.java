package com.amazon.aws.trayapp.source.task.assignment;

import com.amazon.aws.trayapp.source.chunking.preparation.PreparedCsvChunk;
import com.amazon.aws.trayapp.source.chunking.preparation.PreparedCsvChunkService;
import com.amazon.aws.trayapp.source.chunking.staging.StagingAssignmentService;
import com.amazon.aws.trayapp.source.chunking.staging.StagingChunkId;
import com.amazon.aws.trayapp.source.job.Job;
import com.amazon.aws.trayapp.source.job.JobCanceledEvent;
import com.amazon.aws.trayapp.source.job.JobFailedEvent;
import com.amazon.aws.trayapp.source.job.JobStatus;
import com.amazon.aws.trayapp.source.task.dto.AssignedTaskChunk;
import com.amazon.aws.trayapp.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.trayapp.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.trayapp.source.task.dto.TaskExecutionPlan;
import com.amazon.aws.trayapp.source.task.model.Task;
import com.amazon.aws.trayapp.source.task.model.TaskStatus;
import com.amazon.aws.trayapp.source.task.reservation.AssignedTask;
import com.amazon.aws.trayapp.source.task.reservation.InMemoryTaskQueue;
import com.amazon.aws.trayapp.worker.event.LocalWorkAvailableEvent;
import com.amazon.aws.trayapp.worker.result.QueryResult;
import com.amazon.aws.trayapp.worker.result.QueryResultArtifact;
import com.amazon.aws.trayapp.worker.result.TaskResult;
import com.amazon.aws.trayapp.worker.status.WorkerStatusTracker;

import com.amazon.aws.trayapp.config.SourceProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Coordinates task queue assignment, worker ownership checks, timeout retries,
 * and result recording for the active source job.
 *
 * <p>Task results are accepted synchronously only after the reporting worker's
 * ownership has been verified and released. The actual result insertion and
 * final merge run asynchronously in {@link TaskResultRecorder}. Package-private
 * completion methods below let that recorder re-check the active job before it
 * mutates assignment state. {@link ResultMergeService} independently validates
 * the job id while holding its store lock, preventing a delayed result from an
 * older job from entering a newer job's store.</p>
 */
@Service
public class TaskAssignmentService {

    private static final Logger log = LoggerFactory.getLogger(TaskAssignmentService.class);

    private static final int MAX_TASK_ATTEMPTS = 5;

    private final InMemoryTaskQueue taskQueue = new InMemoryTaskQueue();
    private final TaskResultRecorder taskResultRecorder;
    private final ApplicationEventPublisher eventPublisher;
    private final Duration taskTimeout;
    private final StagingAssignmentService stagingAssignmentService;
    private final PreparedCsvChunkService preparedCsvChunkService;
    private final WorkerStatusTracker workerStatusTracker;

    @Autowired
    public TaskAssignmentService(TaskResultRecorder taskResultRecorder,
                                 ApplicationEventPublisher eventPublisher,
                                 StagingAssignmentService stagingAssignmentService,
                                 PreparedCsvChunkService preparedCsvChunkService,
                                 WorkerStatusTracker workerStatusTracker,
                                 SourceProperties sourceProperties) {
        this(taskResultRecorder, eventPublisher, stagingAssignmentService, preparedCsvChunkService,
                workerStatusTracker, sourceProperties.getTask().getAssignment().getTimeout());
    }

    public TaskAssignmentService(TaskResultRecorder taskResultRecorder,
                                 ApplicationEventPublisher eventPublisher,
                                 StagingAssignmentService stagingAssignmentService,
                                 PreparedCsvChunkService preparedCsvChunkService,
                                 WorkerStatusTracker workerStatusTracker,
                                 Duration taskTimeout) {
        this.taskResultRecorder = taskResultRecorder;
        this.eventPublisher = eventPublisher;
        this.stagingAssignmentService = stagingAssignmentService;
        this.preparedCsvChunkService = preparedCsvChunkService;
        this.workerStatusTracker = workerStatusTracker;
        this.taskTimeout = taskTimeout;
    }

    public synchronized void start(Job job) {
        taskQueue.start(job);
        taskResultRecorder.start(job.jobId());
        log.info("Started task assignment for job {} with {} task(s), localWorkerEnabled={}",
                shortId(job.jobId()), job.tasks().size(), workerStatusTracker.isEnabled());
    }

    /**
     * Cancels the active task assignment state for the given running job.
     * <p>Clears the task queue and marks the job as cancelled while holding its lock,
     * calls other components outside the lock for safety.</p>
     *
     * @param job active running job to cancel
     * @return true iff the job was running and its assignment state was canceled.
     */
    public boolean cancel(Job job) {
        UUID jobId;
        synchronized (this) {
            if (job == null || job.status() != JobStatus.RUNNING) {
                return false;
            }

            jobId = job.jobId();
            int pendingTasks = taskQueue.pendingTaskCount();
            int assignedTasks = taskQueue.assignedTaskCount();
            log.info("Canceling task assignment for job {}; pendingTasks={}, assignedTasks={}",
                    shortId(jobId), pendingTasks, assignedTasks);
            taskQueue.clearActiveJob(jobId);
            log.info("Cleared task queue for canceled job {}; pendingTasks=0, assignedTasks=0",
                    shortId(jobId));
            job.markCanceled();
            log.info("Marked job {} as CANCELED; source job is no longer assignable",
                    shortId(jobId));
        }

        taskResultRecorder.cancel(jobId);
        eventPublisher.publishEvent(new JobCanceledEvent(jobId));
        log.info("Published cancellation cleanup event for job {}", shortId(jobId));
        return true;
    }

    public synchronized Optional<LocalTaskAssignment> assignNextLocalTask(UUID workerId) {
        return reserveLocalTask(workerId)
                .map(assignedTask -> {
                    Task task = assignedTask.task();
                    if (!task.sourceOwned()) {
                        log.info("[assignment] source claimed remote-eligible task {} chunk={}",
                                shortId(task.taskId()), shortChunkId(task.stagingChunkId()));
                    }
                    return toLocalAssignment(assignedTask.job(), task);
                });
    }

    public synchronized Optional<TaskAssignmentResponse> assignNextRemoteTask(UUID workerId) {
        return reserveRemoteTask(workerId)
                .map(assignedTask -> {
                    Task task = assignedTask.task();
                    if (log.isDebugEnabled()) {
                        boolean cached = stagingAssignmentService.isCachedBy(
                                workerId,
                                task.stagingChunkId());
                        log.debug("[assignment] worker {} claimed task {} chunk={} cached={}",
                                shortId(workerId),
                                shortId(task.taskId()),
                                shortChunkId(task.stagingChunkId()),
                                cached);
                    }
                    return toRemoteAssignment(assignedTask.job(), task);
                });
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
        return acceptTaskResult(taskId, workerId, result);
    }

    public synchronized boolean recordTaskArtifact(
            UUID taskId,
            UUID workerId,
            QueryResultArtifact artifact) {
        return acceptTaskResult(taskId, workerId, artifact);
    }

    private boolean acceptTaskResult(UUID taskId, UUID workerId, TaskResult result) {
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

    /**
     * Returns a claimed task to the pending queue when a remote worker yields it
     * before execution.
     */
    public synchronized boolean releaseTask(UUID taskId, UUID workerId) {
        Optional<Task> releasedTask = releaseAssignedTask(taskId, workerId);
        if (releasedTask.isEmpty()) {
            return false;
        }

        taskQueue.requeueReleasedTask(releasedTask.get());
        failJobIfExhausted(releasedTask.get());
        eventPublisher.publishEvent(new LocalWorkAvailableEvent());
        return true;
    }

    @Scheduled(fixedDelayString = "${source.task.assignment.retry-delay-ms:1000}")
    public void resetTimedOutTasks() {
        int requeuedTasks = requeueTasksAssignedBefore(Instant.now().minus(taskTimeout));
        if (requeuedTasks > 0) {
            eventPublisher.publishEvent(new LocalWorkAvailableEvent());
        }
    }

    synchronized int requeueTasksAssignedBefore(Instant assignedBefore) {
        List<Task> requeuedTasks = taskQueue.requeueTasksAssignedBefore(assignedBefore);
        for (Task task : requeuedTasks) {
            boolean stagingOwnershipReleased =
                    stagingAssignmentService.evictTimedOutTask(task.stagingChunkId());
            log.warn("Requeued timed-out task {} assigned before {}", shortId(task.taskId()), assignedBefore);
            failJobIfExhausted(task);
            if (stagingOwnershipReleased) {
                log.warn("[assignment] released staging ownership for timed-out task {} chunk={}",
                        shortId(task.taskId()), shortChunkId(task.stagingChunkId()));
            }
        }
        return requeuedTasks.size();
    }

    private Optional<AssignedTask> reserveLocalTask(UUID workerId) {
        if (taskQueue.activeJob()
                .map(job -> job.status() != JobStatus.RUNNING)
                .orElse(false)) {
            return Optional.empty();
        }

        // Prefer work no worker has staged. When only staged work is left, take that
        // too: the source must not sit idle, and the worker holding the chunk may
        // be gone.
        Instant now = Instant.now();
        return taskQueue.reserveNextLocalTask(
                        workerId,
                        now,
                        task -> !stagingAssignmentService.isAssigned(task.stagingChunkId()))
                .or(() -> taskQueue.reserveNextLocalTask(workerId, now, task -> true));
    }

    private Optional<AssignedTask> reserveRemoteTask(UUID workerId) {
        if (taskQueue.activeJob()
                .map(job -> job.status() != JobStatus.RUNNING || job.localOnly())
                .orElse(false)) {
            return Optional.empty();
        }
        return taskQueue.reserveNextRemoteTask(
                workerId,
                Instant.now(),
                task -> stagingAssignmentService.isCachedBy(
                        workerId,
                        task.stagingChunkId()),
                task -> stagingAssignmentService.isCachedBy(
                        workerId,
                        task.stagingChunkId())
                        || !stagingAssignmentService.isAssigned(task.stagingChunkId()),
                workerStatusTracker.isEnabled());
    }

    private LocalTaskAssignment toLocalAssignment(Job job, Task task) {
        return new LocalTaskAssignment(
                task.taskId(),
                job.jobId(),
                job.filePath(),
                job.headerBoundary(),
                task.chunkBoundary(),
                preparedChunkFile(task),
                executionPlan(job, task)
        );
    }

    private TaskAssignmentResponse toRemoteAssignment(Job job, Task task) {
        return new TaskAssignmentResponse(
                task.taskId(),
                job.jobId(),
                executionPlan(job, task),
                task.stagingChunkId()
        );
    }

    private TaskExecutionPlan executionPlan(Job job, Task task) {
        return new TaskExecutionPlan(
                task.perChunkSql(),
                job.schema(),
                job.resultTransportFormat());
    }

    private AssignedTaskChunk toAssignedTaskChunk(Job job, Task task) {
        return new AssignedTaskChunk(
                job.filePath(),
                job.headerBoundary(),
                task.chunkBoundary(),
                preparedChunkFile(task)
        );
    }

    private Path preparedChunkFile(Task task) {
        if (task.stagingChunkId() == null) {
            return task.preparedChunkFile();
        }
        return preparedCsvChunkService.readyChunk(task.stagingChunkId())
                .map(PreparedCsvChunk::chunkFile)
                .orElse(task.preparedChunkFile());
    }

    /**
     * Revalidates that an asynchronously recorded result still belongs to the
     * currently active job.
     */
    synchronized boolean isActiveJob(UUID jobId) {
        return taskQueue.activeJob()
                .map(job -> jobId.equals(job.jobId()))
                .orElse(false);
    }

    /**
     * Returns the active job once every task has contributed one partial result.
     *
     * <p>{@link TaskResultRecorder} processes results on a single thread, and
     * {@code ResultMergeService} counts unique task ids. Consequently only the
     * callback that inserts the final missing result can satisfy this condition;
     * no additional merge-submitted flag is required.</p>
     */
    synchronized Optional<Job> completedJob(UUID jobId, int partialResultCount) {
        Optional<Job> job = taskQueue.activeJob();
        if (job.isEmpty()
                || !jobId.equals(job.get().jobId())
                || job.get().tasks().isEmpty()
                || job.get().status() != JobStatus.RUNNING
                || partialResultCount != job.get().tasks().size()) {
            return Optional.empty();
        }

        return job;
    }

    synchronized boolean markActiveJobCompleted(UUID jobId) {
        Optional<Job> activeJob = taskQueue.activeJob();
        if (activeJob.isEmpty()
                || !jobId.equals(activeJob.get().jobId())
                || activeJob.get().status() != JobStatus.RUNNING) {
            return false;
        }

        activeJob.get().markCompleted();
        return true;
    }

    /**
     * Marks a job failed only if it is still the active job. This guard matters
     * because result recording happens after the HTTP/local completion call has
     * returned and a different job may have started in the meantime.
     */
    synchronized void markActiveJobFailed(UUID jobId, String reason, RuntimeException e) {
        Optional<Job> activeJob = taskQueue.activeJob();
        if (activeJob.isPresent() && jobId.equals(activeJob.get().jobId())) {
            log.warn("Marking job {} failed because {}: {}",
                    shortId(jobId), reason, e.getMessage());
            failActiveJob(reason + ": " + e.getMessage());
        }
    }

    /**
     * Fails the job as soon as a task fails on the source. A bad cell or an invalid
     * cast fails the same way on every retry, so the user should see it now.
     */
    public synchronized void failLocalTask(UUID jobId, UUID taskId, String reason) {
        boolean active = taskQueue.activeJob()
                .filter(job -> job.jobId().equals(jobId))
                .isPresent();
        if (active) {
            log.warn("Local task {} failed the job", shortId(taskId));
            failActiveJob(reason);
        }
    }

    private void failJobIfExhausted(Task task) {
        if (task.attempts() >= MAX_TASK_ATTEMPTS) {
            failActiveJob("task " + shortId(task.taskId()) + " failed after "
                    + task.attempts() + " attempts");
        }
    }

    private void failActiveJob(String reason) {
        Optional<Job> activeJob = taskQueue.activeJob();
        if (activeJob.isEmpty() || activeJob.get().status() != JobStatus.RUNNING) {
            return;
        }

        Job job = activeJob.get();
        job.markFailed(reason);
        log.warn("Job {} marked failed: {}", shortId(job.jobId()), reason);
        eventPublisher.publishEvent(new JobFailedEvent(job.jobId()));
    }

    private String shortId(UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
    }

    private String shortChunkId(StagingChunkId chunkId) {
        return chunkId == null
                ? "none"
                : shortId(chunkId.generationId()) + ":" + chunkId.chunkIndex();
    }

}
