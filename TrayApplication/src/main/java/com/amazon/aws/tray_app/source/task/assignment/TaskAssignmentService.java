package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.instrumentation.BenchmarkConditions;
import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.source.benchmark.BaselineBenchmarkService;
import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobCompletedEvent;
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
import org.springframework.beans.factory.DisposableBean;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Coordinates task queue assignment, worker ownership checks, timeout retries,
 * and result recording for the active source job.
 */
@Service
public class TaskAssignmentService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(TaskAssignmentService.class);

    private final InMemoryTaskQueue taskQueue = new InMemoryTaskQueue();
    private final ResultMergeService resultMergeService;
    private final ApplicationEventPublisher eventPublisher;
    private final TaskMetricsCollector metricsCollector;
    private final BaselineBenchmarkService baselineBenchmarkService;
    private final Duration taskTimeout;
    private final ExecutorService resultRecorder = Executors.newSingleThreadExecutor(namedThreadFactory("result-recorder"));

    private boolean mergeSubmitted;
    private PhaseStats resultStats = new PhaseStats();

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
        mergeSubmitted = false;
        resultStats = new PhaseStats();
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
                    resultRecorder.execute(() -> recordPendingResult(new PendingResult(jobId, task, workerId, result)));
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
    public void destroy() {
        resultRecorder.shutdownNow();
    }

    private void recordPendingResult(PendingResult pending) {
        try {
            if (!isActiveJob(pending.jobId())) {
                log.warn("Ignoring result for task {} from worker {} because job {} is no longer active",
                        shortId(pending.task().taskId()), shortId(pending.workerId()), shortId(pending.jobId()));
                return;
            }

            long insertStart = System.nanoTime();
            resultMergeService.addPartialResult(pending.task().taskId(), pending.result());
            recordResultPhase("result-insert", System.nanoTime() - insertStart);
            pending.task().markCompleted();
            completeJobIfDone(pending.jobId());
        } catch (RuntimeException e) {
            markActiveJobFailed(pending.jobId(), "task " + shortId(pending.task().taskId())
                    + " result could not be recorded", e);
        }
    }

    private void completeJobIfDone(UUID jobId) {
        Job jobToMerge;
        synchronized (this) {
            Optional<Job> job = taskQueue.activeJob();
            if (job.isEmpty()
                    || !jobId.equals(job.get().jobId())
                    || job.get().tasks().isEmpty()
                    || job.get().status() != JobStatus.RUNNING
                    || mergeSubmitted
                    || resultMergeService.partialResultCount() != job.get().tasks().size()) {
                return;
            }

            mergeSubmitted = true;
            jobToMerge = job.get();
        }

        log.info("All {} partial result(s) received for job {}; starting merge",
                jobToMerge.tasks().size(), shortId(jobToMerge.jobId()));
        mergeCompletedJob(jobToMerge);
    }

    private void mergeCompletedJob(Job job) {
        long mergeMs;
        try {
            long t0 = System.nanoTime();
            resultMergeService.merge(job.combineSql());
            long mergeNanos = System.nanoTime() - t0;
            recordResultPhase("merge", mergeNanos);
            mergeMs = mergeNanos / 1_000_000;
            job.markCompleted();
            log.info("Job {} marked completed after merge", shortId(job.jobId()));
        } catch (RuntimeException e) {
            markActiveJobFailed(job.jobId(), "merge failed", e);
            return;
        }

        long wallMs = Duration.between(job.startedAt(), Instant.now()).toMillis();
        BenchmarkConditions conditions = buildConditions(job);
        metricsCollector.recordJobComplete(conditions, wallMs, mergeMs);

        if (job.tasks().isEmpty()) return;
        long baselineStart = System.nanoTime();
        long baselineMs = baselineBenchmarkService.runBaselineMs(
                job.filePath(), job.schema(), job.tasks().get(0).perChunkSql());
        recordResultPhase("baseline", System.nanoTime() - baselineStart);
        if (baselineMs >= 0) {
            metricsCollector.recordBaseline(conditions, wallMs, baselineMs);
        }
        metricsCollector.recordSourceResultComplete(resultStats);
        eventPublisher.publishEvent(new JobCompletedEvent(job.jobId()));
    }

    private void recordResultPhase(String phase, long nanos) {
        resultStats.recordPhase(phase, nanos);
    }

    private boolean isActiveJob(UUID jobId) {
        synchronized (this) {
            return taskQueue.activeJob()
                    .map(job -> jobId.equals(job.jobId()))
                    .orElse(false);
        }
    }

    private void markActiveJobFailed(UUID jobId, String reason, RuntimeException e) {
        synchronized (this) {
            Optional<Job> activeJob = taskQueue.activeJob();
            if (activeJob.isPresent() && jobId.equals(activeJob.get().jobId())) {
                log.warn("Marking job {} failed because {}: {}",
                        shortId(jobId), reason, e.getMessage());
                activeJob.get().markFailed();
            }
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

    private static ThreadFactory namedThreadFactory(String threadName) {
        return runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(true);
            return thread;
        };
    }

    private record PendingResult(UUID jobId, Task task, UUID workerId, QueryResult result) {}

}
