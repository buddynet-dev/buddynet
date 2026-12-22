package com.amazon.aws.trayapp.source.task.assignment;

import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;
import com.amazon.aws.trayapp.source.chunking.preparation.PreparedCsvChunk;
import com.amazon.aws.trayapp.source.chunking.preparation.PreparedCsvChunkService;
import com.amazon.aws.trayapp.source.chunking.staging.StagingAssignmentService;
import com.amazon.aws.trayapp.source.job.Job;
import com.amazon.aws.trayapp.source.job.JobCanceledEvent;
import com.amazon.aws.trayapp.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.trayapp.source.job.JobFailedEvent;
import com.amazon.aws.trayapp.source.job.JobStatus;
import com.amazon.aws.trayapp.source.query.dto.ResultTransportFormat;
import com.amazon.aws.trayapp.source.schema.ColumnDefinition;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import com.amazon.aws.trayapp.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.trayapp.source.task.model.Task;
import com.amazon.aws.trayapp.source.task.model.TaskStatus;
import com.amazon.aws.trayapp.source.chunking.staging.StagingChunkId;
import com.amazon.aws.trayapp.instrumentation.TaskMetricsCollector;
import com.amazon.aws.trayapp.source.benchmark.BaselineBenchmarkService;
import com.amazon.aws.trayapp.source.task.result.ResultMergeService;
import com.amazon.aws.trayapp.worker.event.LocalWorkAvailableEvent;
import com.amazon.aws.trayapp.worker.result.QueryResult;
import com.amazon.aws.trayapp.worker.status.WorkerStatusTracker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskAssignmentServiceTest {

    private TaskAssignmentService taskAssignmentService;
    private ApplicationEventPublisher eventPublisher;
    private StagingAssignmentService stagingAssignmentService;
    private PreparedCsvChunkService preparedCsvChunkService;
    private Job job;

    @BeforeEach
    void setUp() {
        eventPublisher = mock(ApplicationEventPublisher.class);
        stagingAssignmentService = mock(StagingAssignmentService.class);
        preparedCsvChunkService = mock(PreparedCsvChunkService.class);
        taskAssignmentService = newTaskAssignmentService(
                eventPublisher,
                stagingAssignmentService,
                preparedCsvChunkService);
        job = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(
                        new Task(UUID.randomUUID(), new ChunkBoundary(1, 10), "SELECT * FROM data", null, null, false),
                        new Task(UUID.randomUUID(), new ChunkBoundary(10, 20), "SELECT * FROM data", null, null, false)),
                0);
        taskAssignmentService.start(job);
    }

    @Test
    void assignNextTask_assignsTaskFromActiveJob() {
        UUID workerId = UUID.randomUUID();

        Optional<TaskAssignmentResponse> assignment = taskAssignmentService.assignNextRemoteTask(workerId);

        assertThat(assignment).isPresent();
        Task task = taskById(assignment.get().taskId());
        assertThat(task.status()).isEqualTo(TaskStatus.ASSIGNED);
        assertThat(task.assignedWorkerId()).isEqualTo(workerId);
        assertThat(assignment.get().executionPlan().schema()).isEqualTo(schema());
        assertThat(assignment.get().executionPlan().resultTransportFormat())
                .isEqualTo(ResultTransportFormat.QUERY_RESULT_JSON);
        assertThat(taskStatuses()).containsExactlyInAnyOrder(TaskStatus.ASSIGNED, TaskStatus.PENDING);
    }

    @Test
    void assignmentsUseJobResultTransportFormat() {
        TaskAssignmentService remoteService = newTaskAssignmentService(
                eventPublisher,
                stagingAssignmentService,
                preparedCsvChunkService);
        Task remoteTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(1, 10),
                "SELECT * FROM data",
                null,
                null,
                false);
        Job remoteArrowJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.ARROW_IPC_STREAM,
                JobStatus.RUNNING,
                List.of(remoteTask),
                0);
        remoteService.start(remoteArrowJob);

        TaskAssignmentResponse remoteAssignment =
                remoteService.assignNextRemoteTask(UUID.randomUUID())
                        .orElseThrow();

        assertThat(remoteAssignment.executionPlan().resultTransportFormat())
                .isEqualTo(ResultTransportFormat.ARROW_IPC_STREAM);

        WorkerStatusTracker workerStatusTracker = new WorkerStatusTracker();
        TaskAssignmentService localService = newTaskAssignmentService(
                eventPublisher,
                stagingAssignmentService,
                preparedCsvChunkService,
                workerStatusTracker);
        Task localTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(1, 10),
                "SELECT * FROM data",
                null,
                null,
                true);
        Job localArrowJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.ARROW_IPC_STREAM,
                JobStatus.RUNNING,
                List.of(localTask),
                0);
        localService.start(localArrowJob);

        var localAssignment = localService.assignNextLocalTask(UUID.randomUUID())
                .orElseThrow();

        assertThat(localAssignment.executionPlan().resultTransportFormat())
                .isEqualTo(ResultTransportFormat.ARROW_IPC_STREAM);
    }

    @Test
    void assignNextRemoteTask_skipsSourceOwnedTasksWhenLocalWorkerIsEnabled() {
        WorkerStatusTracker workerStatusTracker = new WorkerStatusTracker();
        TaskAssignmentService reservingService = newTaskAssignmentService(
                eventPublisher,
                stagingAssignmentService,
                preparedCsvChunkService,
                workerStatusTracker);
        Task localTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(1, 10),
                "SELECT * FROM data",
                null,
                null,
                true);
        Task remoteTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(10, 20),
                "SELECT * FROM data",
                null,
                null,
                false);
        Job sourceOwnedJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(localTask, remoteTask),
                0);
        reservingService.start(sourceOwnedJob);

        TaskAssignmentResponse assignment =
                reservingService.assignNextRemoteTask(UUID.randomUUID())
                        .orElseThrow();

        assertThat(assignment.taskId()).isEqualTo(remoteTask.taskId());
        assertThat(localTask.status()).isEqualTo(TaskStatus.PENDING);
        assertThat(reservingService.assignNextRemoteTask(UUID.randomUUID()))
                .isEmpty();
    }

    @Test
    void assignNextLocalTask_prefersSourceOwnedTasks() {
        WorkerStatusTracker workerStatusTracker = new WorkerStatusTracker();
        TaskAssignmentService reservingService = newTaskAssignmentService(
                eventPublisher,
                stagingAssignmentService,
                preparedCsvChunkService,
                workerStatusTracker);
        Task remoteTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(1, 10),
                "SELECT * FROM data",
                null,
                null,
                false);
        Task localTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(10, 20),
                "SELECT * FROM data",
                null,
                null,
                true);
        Job sourceOwnedJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(remoteTask, localTask),
                0);
        reservingService.start(sourceOwnedJob);

        var assignment = reservingService.assignNextLocalTask(UUID.randomUUID())
                .orElseThrow();

        assertThat(assignment.taskId()).isEqualTo(localTask.taskId());
        assertThat(localTask.assignedLocally()).isTrue();
        assertThat(remoteTask.status()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void assignNextLocalTask_takesStagedTaskWhenNothingElseIsLeft() {
        WorkerStatusTracker workerStatusTracker = new WorkerStatusTracker();
        TaskAssignmentService reservingService = newTaskAssignmentService(
                eventPublisher,
                stagingAssignmentService,
                preparedCsvChunkService,
                workerStatusTracker);
        StagingChunkId chunkId = new StagingChunkId(
                UUID.randomUUID(),
                UUID.randomUUID(),
                0);
        Task remoteTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(1, 10),
                "SELECT * FROM data",
                null,
                chunkId,
                false);
        Job stagedJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(remoteTask),
                0);
        reservingService.start(stagedJob);
        when(stagingAssignmentService.isAssigned(chunkId)).thenReturn(true);

        assertThat(reservingService.assignNextLocalTask(UUID.randomUUID()))
                .get()
                .extracting(LocalTaskAssignment::taskId)
                .isEqualTo(remoteTask.taskId());
        assertThat(remoteTask.assignedLocally()).isTrue();
    }

    @Test
    void failLocalTask_failsTheJobWithTheReason() {
        LocalTaskAssignment task =
                taskAssignmentService.assignNextLocalTask(UUID.randomUUID()).orElseThrow();

        taskAssignmentService.failLocalTask(
                job.jobId(), task.taskId(), "could not convert 'n/a'");

        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.failureReason()).isEqualTo("could not convert 'n/a'");
        verify(eventPublisher).publishEvent(any(JobFailedEvent.class));
    }

    @Test
    void failLocalTask_ignoresAJobThatIsNoLongerActive() {
        taskAssignmentService.failLocalTask(
                UUID.randomUUID(), UUID.randomUUID(), "late");

        assertThat(job.status()).isEqualTo(JobStatus.RUNNING);
    }

    @Test
    void releaseTask_failsTheJobAfterRepeatedAttempts() {
        Task onlyTask = new Task(
                UUID.randomUUID(), new ChunkBoundary(1, 10), "SELECT * FROM data", null, null, false);
        Job retriedJob = jobWith(onlyTask, false);
        taskAssignmentService.start(retriedJob);
        UUID workerId = UUID.randomUUID();

        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThat(retriedJob.status()).isEqualTo(JobStatus.RUNNING);
            taskAssignmentService.assignNextRemoteTask(workerId).orElseThrow();
            taskAssignmentService.releaseTask(onlyTask.taskId(), workerId);
        }

        assertThat(retriedJob.status()).isEqualTo(JobStatus.FAILED);
        assertThat(retriedJob.failureReason()).contains("failed after 5 attempts");
    }

    @Test
    void localTasks_neverTimeOut() {
        LocalTaskAssignment task =
                taskAssignmentService.assignNextLocalTask(UUID.randomUUID()).orElseThrow();

        assertThat(taskAssignmentService.requeueTasksAssignedBefore(
                Instant.now().plusSeconds(3600))).isZero();
        assertThat(taskById(task.taskId()).status()).isEqualTo(TaskStatus.ASSIGNED);
    }

    @Test
    void localOnlyJobs_areNeverOfferedToRemoteWorkers() {
        Task task = new Task(
                UUID.randomUUID(), new ChunkBoundary(1, 10), "SELECT * FROM data", null, null, false);
        taskAssignmentService.start(jobWith(task, true));

        assertThat(taskAssignmentService.assignNextRemoteTask(UUID.randomUUID())).isEmpty();
        assertThat(taskAssignmentService.assignNextLocalTask(UUID.randomUUID())).isPresent();
    }

    private static Job jobWith(Task task, boolean localOnly) {
        return new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(task),
                0,
                localOnly);
    }

    @Test
    void assignNextLocalTask_claimsUnassignedRemoteTaskAsFallback() {
        WorkerStatusTracker workerStatusTracker = new WorkerStatusTracker();
        TaskAssignmentService reservingService = newTaskAssignmentService(
                eventPublisher,
                stagingAssignmentService,
                preparedCsvChunkService,
                workerStatusTracker);
        StagingChunkId chunkId = new StagingChunkId(
                UUID.randomUUID(),
                UUID.randomUUID(),
                0);
        Task remoteTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(1, 10),
                "SELECT * FROM data",
                null,
                chunkId,
                false);
        Job stagedJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(remoteTask),
                0);
        reservingService.start(stagedJob);

        var assignment = reservingService.assignNextLocalTask(UUID.randomUUID())
                .orElseThrow();

        assertThat(assignment.taskId()).isEqualTo(remoteTask.taskId());
        assertThat(remoteTask.assignedLocally()).isTrue();
    }

    @Test
    void assignNextRemoteTask_drainsPendingTasksWhenLocalWorkerIsDisabled() {
        WorkerStatusTracker workerStatusTracker = new WorkerStatusTracker();
        workerStatusTracker.setEnabled(false);
        TaskAssignmentService reservingService = newTaskAssignmentService(
                eventPublisher,
                stagingAssignmentService,
                preparedCsvChunkService,
                workerStatusTracker);
        Task localTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(1, 10),
                "SELECT * FROM data",
                null,
                null,
                true);
        Job localOnlyJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(localTask),
                0);
        reservingService.start(localOnlyJob);

        assertThat(reservingService.assignNextRemoteTask(UUID.randomUUID()))
                .isPresent();
        assertThat(localTask.assignedLocally()).isFalse();
    }

    @Test
    void assignNextRemoteTask_prefersChunkAlreadyCachedByWorker() {
        UUID workerId = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        UUID generationId = UUID.randomUUID();
        StagingChunkId firstChunkId = new StagingChunkId(fileId, generationId, 0);
        StagingChunkId cachedChunkId = new StagingChunkId(fileId, generationId, 1);
        Task firstTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(1, 10),
                "SELECT * FROM data",
                null,
                firstChunkId,
                false);
        Task cachedTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(10, 20),
                "SELECT * FROM data",
                null,
                cachedChunkId,
                false);
        Job stagedJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(firstTask, cachedTask),
                0);
        taskAssignmentService.start(stagedJob);
        when(stagingAssignmentService.isCachedBy(workerId, cachedChunkId))
                .thenReturn(true);

        TaskAssignmentResponse assignment =
                taskAssignmentService.assignNextRemoteTask(workerId).orElseThrow();

        assertThat(assignment.taskId()).isEqualTo(cachedTask.taskId());
        assertThat(firstTask.status()).isEqualTo(TaskStatus.PENDING);
        assertThat(cachedTask.status()).isEqualTo(TaskStatus.ASSIGNED);
    }

    @Test
    void assignNextRemoteTask_skipsChunkAssignedToAnotherWorker() {
        UUID workerId = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        UUID generationId = UUID.randomUUID();
        StagingChunkId protectedChunkId = new StagingChunkId(fileId, generationId, 0);
        StagingChunkId availableChunkId = new StagingChunkId(fileId, generationId, 1);
        Task protectedTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(1, 10),
                "SELECT * FROM data",
                null,
                protectedChunkId,
                false);
        Task availableTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(10, 20),
                "SELECT * FROM data",
                null,
                availableChunkId,
                false);
        Job stagedJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(protectedTask, availableTask),
                0);
        taskAssignmentService.start(stagedJob);
        when(stagingAssignmentService.isAssigned(protectedChunkId))
                .thenReturn(true);

        TaskAssignmentResponse assignment =
                taskAssignmentService.assignNextRemoteTask(workerId).orElseThrow();

        assertThat(assignment.taskId()).isEqualTo(availableTask.taskId());
        assertThat(protectedTask.status()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void assignNextRemoteTask_waitsWhenAnotherWorkerOwnsOnlyPendingChunk() {
        UUID workerId = UUID.randomUUID();
        StagingChunkId chunkId = new StagingChunkId(
                UUID.randomUUID(),
                UUID.randomUUID(),
                0);
        Task protectedTask = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(1, 10),
                "SELECT * FROM data",
                null,
                chunkId,
                false);
        Job stagedJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(protectedTask),
                0);
        taskAssignmentService.start(stagedJob);
        when(stagingAssignmentService.isAssigned(chunkId)).thenReturn(true);

        assertThat(taskAssignmentService.assignNextRemoteTask(workerId))
                .isEmpty();
        assertThat(protectedTask.status()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void assignedTaskChunk_usesChunkPublishedAfterJobStarted() {
        UUID workerId = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        StagingChunkId chunkId =
                new StagingChunkId(fileId, UUID.randomUUID(), 0);
        Path preparedFile = Path.of("prepared.csv");
        Task task = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(1, 10),
                "SELECT * FROM data",
                null,
                chunkId,
                false);
        Job stagedJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(task),
                0);
        taskAssignmentService.start(stagedJob);
        when(preparedCsvChunkService.readyChunk(chunkId))
                .thenReturn(Optional.of(new PreparedCsvChunk(
                        chunkId,
                        task.chunkBoundary(),
                        preparedFile,
                        9)));

        TaskAssignmentResponse assignment =
                taskAssignmentService.assignNextRemoteTask(workerId).orElseThrow();

        assertThat(taskAssignmentService.assignedTaskChunk(
                assignment.taskId(),
                workerId).orElseThrow().preparedChunkFile())
                .isEqualTo(preparedFile);
    }

    @Test
    void completeTask_completesAssignedTask() {
        UUID workerId = UUID.randomUUID();
        Task task = assignTask(workerId);

        boolean completed = taskAssignmentService.recordTaskResult(task.taskId(), workerId, queryResult(1));
        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(task.status()).isEqualTo(TaskStatus.COMPLETED));

        assertThat(completed).isTrue();
        assertThat(task.status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(taskStatuses()).containsExactlyInAnyOrder(TaskStatus.COMPLETED, TaskStatus.PENDING);
    }

    @Test
    void completeTask_allowsTasksToCompleteOutOfAssignmentOrder() {
        UUID firstWorker = UUID.randomUUID();
        UUID secondWorker = UUID.randomUUID();
        Task firstTask = assignTask(firstWorker);
        Task secondTask = assignTask(secondWorker);

        assertThat(taskAssignmentService.recordTaskResult(secondTask.taskId(), secondWorker, queryResult(2))).isTrue();
        assertThat(taskAssignmentService.recordTaskResult(firstTask.taskId(), firstWorker, queryResult(1))).isTrue();
        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(job.status()).isEqualTo(JobStatus.COMPLETED));

        assertThat(firstTask.status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(secondTask.status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(job.status()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void releaseAssignedTask_removesAssignedTask() {
        UUID workerId = UUID.randomUUID();
        Task task = assignTask(workerId);

        Optional<Task> released = taskAssignmentService.releaseAssignedTask(task.taskId(), workerId);

        assertThat(released).contains(task);
        assertThat(task.status()).isEqualTo(TaskStatus.ASSIGNED);
    }

    @Test
    void releaseTask_requeuesAssignedTaskForAnotherWorker() {
        UUID workerId = UUID.randomUUID();
        Task task = assignTask(workerId);

        assertThat(taskAssignmentService.releaseTask(task.taskId(), workerId)).isTrue();

        assertThat(task.status()).isEqualTo(TaskStatus.PENDING);
        TaskAssignmentResponse reassigned = taskAssignmentService.assignNextRemoteTask(UUID.randomUUID()).orElseThrow();
        assertThat(reassigned.taskId()).isNotEqualTo(task.taskId());
        TaskAssignmentResponse retried = taskAssignmentService.assignNextRemoteTask(UUID.randomUUID()).orElseThrow();
        assertThat(retried.taskId()).isEqualTo(task.taskId());
    }

    @Test
    void requeueTasksAssignedBefore_requeuesExpiredAssignedTasks() {
        Task task = assignTask(UUID.randomUUID());

        int requeuedTasks = taskAssignmentService.requeueTasksAssignedBefore(Instant.now().plusSeconds(1));

        assertThat(requeuedTasks).isEqualTo(1);
        assertThat(task.status()).isEqualTo(TaskStatus.PENDING);
        assertThat(taskStatuses()).containsExactly(TaskStatus.PENDING, TaskStatus.PENDING);
    }

    @Test
    void requeueTasksAssignedBefore_releasesTimedOutStagingOwnership() {
        UUID workerId = UUID.randomUUID();
        StagingChunkId chunkId = new StagingChunkId(
                UUID.randomUUID(),
                UUID.randomUUID(),
                0);
        Task task = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(1, 10),
                "SELECT * FROM data",
                null,
                chunkId,
                false);
        Job stagedJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(task),
                0);
        taskAssignmentService.start(stagedJob);
        when(stagingAssignmentService.isCachedBy(workerId, chunkId))
                .thenReturn(true);
        when(stagingAssignmentService.evictTimedOutTask(chunkId))
                .thenReturn(true);
        taskAssignmentService.assignNextRemoteTask(workerId).orElseThrow();

        int requeuedTasks = taskAssignmentService.requeueTasksAssignedBefore(
                Instant.now().plusSeconds(1));

        assertThat(requeuedTasks).isEqualTo(1);
        assertThat(task.status()).isEqualTo(TaskStatus.PENDING);
        verify(stagingAssignmentService).evictTimedOutTask(chunkId);
    }

    @Test
    void requeueTasksAssignedBefore_movesExpiredTaskBehindWaitingTasks() {
        Task timedOutTask = assignTask(UUID.randomUUID());
        taskAssignmentService.requeueTasksAssignedBefore(Instant.now().plusSeconds(1));

        Task nextTask = assignTask(UUID.randomUUID());
        Task retriedTask = assignTask(UUID.randomUUID());

        assertThat(nextTask.taskId()).isNotEqualTo(timedOutTask.taskId());
        assertThat(retriedTask.taskId()).isEqualTo(timedOutTask.taskId());
    }

    @Test
    void requeueTasksAssignedBefore_stopsWhenOldestAssignedTaskIsStillFresh() {
        Task task = assignTask(UUID.randomUUID());

        int requeuedTasks = taskAssignmentService.requeueTasksAssignedBefore(Instant.now().minusSeconds(1));

        assertThat(requeuedTasks).isZero();
        assertThat(task.status()).isEqualTo(TaskStatus.ASSIGNED);
        assertThat(taskStatuses()).containsExactlyInAnyOrder(TaskStatus.ASSIGNED, TaskStatus.PENDING);
    }

    @Test
    void taskOperations_whenNoActiveJob_returnEmptyValues() {
        TaskAssignmentService emptyService =
                newTaskAssignmentService(
                        eventPublisher,
                        stagingAssignmentService,
                        preparedCsvChunkService);

        assertThat(emptyService.assignNextRemoteTask(UUID.randomUUID())).isEmpty();
        assertThat(emptyService.releaseAssignedTask(UUID.randomUUID(), UUID.randomUUID())).isEmpty();
        assertThat(emptyService.recordTaskResult(UUID.randomUUID(), UUID.randomUUID(), queryResult(1))).isFalse();
        assertThat(emptyService.requeueTasksAssignedBefore(Instant.now())).isZero();
    }

    @Test
    void resetTimedOutTasks_publishesEventWhenTaskIsRequeued() {
        UUID workerId = UUID.randomUUID();
        Task task = assignTask(workerId);
        task.markAssigned(workerId, Instant.now().minusSeconds(20), false);

        taskAssignmentService.resetTimedOutTasks();

        verify(eventPublisher).publishEvent(any(LocalWorkAvailableEvent.class));
    }

    @Test
    void resetTimedOutTasks_doesNotPublishEventWhenNoTaskIsRequeued() {
        taskAssignmentService.resetTimedOutTasks();

        verify(eventPublisher, never()).publishEvent(any(LocalWorkAvailableEvent.class));
    }

    @Test
    void releaseAssignedTask_whenWorkerDoesNotOwnTask_returnsEmpty() {
        Task task = assignTask(UUID.randomUUID());

        Optional<Task> released = taskAssignmentService.releaseAssignedTask(task.taskId(), UUID.randomUUID());

        assertThat(released).isEmpty();
        assertThat(task.status()).isEqualTo(TaskStatus.ASSIGNED);
    }

    @Test
    void completeTask_whenWorkerDoesNotOwnTask_returnsFalse() {
        Task task = assignTask(UUID.randomUUID());

        boolean completed = taskAssignmentService.recordTaskResult(task.taskId(), UUID.randomUUID(), queryResult(1));

        assertThat(completed).isFalse();
        assertThat(task.status()).isEqualTo(TaskStatus.ASSIGNED);
    }

    @Test
    void completeTask_whenMergeFails_marksJobFailed() {
        Job failingJob = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT missing_column FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(
                        new Task(UUID.randomUUID(), new ChunkBoundary(1, 10), "SELECT * FROM data", null, null, false),
                        new Task(UUID.randomUUID(), new ChunkBoundary(10, 20), "SELECT * FROM data", null, null, false)),
                0);
        taskAssignmentService.start(failingJob);

        UUID firstWorker = UUID.randomUUID();
        UUID secondWorker = UUID.randomUUID();
        Task firstTask = assignTask(failingJob, firstWorker);
        Task secondTask = assignTask(failingJob, secondWorker);

        assertThat(taskAssignmentService.recordTaskResult(firstTask.taskId(), firstWorker, queryResult(1))).isTrue();
        assertThat(taskAssignmentService.recordTaskResult(secondTask.taskId(), secondWorker, queryResult(2))).isTrue();
        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(failingJob.status()).isEqualTo(JobStatus.FAILED));
        assertThat(failingJob.status()).isEqualTo(JobStatus.FAILED);
    }

    @Test
    void completeTask_whenResultShapeIsInvalid_marksJobFailed() {
        UUID workerId = UUID.randomUUID();
        Task task = assignTask(workerId);
        QueryResult invalidResult = new QueryResult(
                List.of("value", "region"),
                List.of("INTEGER"),
                List.of(List.of(1, "west")));

        assertThat(taskAssignmentService.recordTaskResult(task.taskId(), workerId, invalidResult)).isTrue();
        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(job.status()).isEqualTo(JobStatus.FAILED));
        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(task.status()).isEqualTo(TaskStatus.ASSIGNED);
        assertThat(taskAssignmentService.assignNextRemoteTask(UUID.randomUUID())).isEmpty();
    }

    @Test
    void cancel_stopsAssignmentsAndRejectsLateResults() {
        UUID workerId = UUID.randomUUID();
        Task task = assignTask(workerId);

        assertThat(taskAssignmentService.cancel(job)).isTrue();

        assertThat(job.status()).isEqualTo(JobStatus.CANCELED);
        assertThat(taskAssignmentService.assignNextRemoteTask(UUID.randomUUID())).isEmpty();
        assertThat(taskAssignmentService.recordTaskResult(task.taskId(), workerId, queryResult(1))).isFalse();
        assertThat(task.status()).isEqualTo(TaskStatus.ASSIGNED);
        verify(eventPublisher).publishEvent(any(JobCanceledEvent.class));
    }

    @Test
    void cancel_whenJobIsNotRunning_returnsFalse() {
        job.markFailed("boom");

        assertThat(taskAssignmentService.cancel(job)).isFalse();

        verify(eventPublisher, never()).publishEvent(any(JobCanceledEvent.class));
    }

    private List<TaskStatus> taskStatuses() {
        return job.tasks().stream()
                .map(Task::status)
                .toList();
    }

    private Task assignTask(UUID workerId) {
        TaskAssignmentResponse assignment = taskAssignmentService.assignNextRemoteTask(workerId).orElseThrow();
        return taskById(assignment.taskId());
    }

    private Task assignTask(Job sourceJob, UUID workerId) {
        TaskAssignmentResponse assignment = taskAssignmentService.assignNextRemoteTask(workerId).orElseThrow();
        return sourceJob.tasks().stream()
                .filter(task -> task.taskId().equals(assignment.taskId()))
                .findFirst()
                .orElseThrow();
    }

    private Task taskById(UUID taskId) {
        return job.tasks().stream()
                .filter(task -> task.taskId().equals(taskId))
                .findFirst()
                .orElseThrow();
    }

    private static QueryResult queryResult(int value) {
        return new QueryResult(
                List.of("value"),
                List.of("INTEGER"),
                List.of(List.of(value)));
    }

    private static TaskAssignmentService newTaskAssignmentService(
            ApplicationEventPublisher eventPublisher,
            StagingAssignmentService stagingAssignmentService,
            PreparedCsvChunkService preparedCsvChunkService) {
        WorkerStatusTracker workerStatusTracker = new WorkerStatusTracker();
        workerStatusTracker.setEnabled(false);
        return newTaskAssignmentService(
                eventPublisher,
                stagingAssignmentService,
                preparedCsvChunkService,
                workerStatusTracker);
    }

    private static TaskAssignmentService newTaskAssignmentService(
            ApplicationEventPublisher eventPublisher,
            StagingAssignmentService stagingAssignmentService,
            PreparedCsvChunkService preparedCsvChunkService,
            WorkerStatusTracker workerStatusTracker) {
        TaskResultRecorder taskResultRecorder = new TaskResultRecorder(
                new ResultMergeService(),
                eventPublisher,
                new JobBenchmarkReporter(
                        mock(TaskMetricsCollector.class),
                        mock(BaselineBenchmarkService.class)));
        return new TaskAssignmentService(
                taskResultRecorder,
                eventPublisher,
                stagingAssignmentService,
                preparedCsvChunkService,
                workerStatusTracker,
                Duration.ofSeconds(10));
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(new ColumnDefinition("value", "INTEGER")));
    }
}

