package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobCanceledEvent;
import com.amazon.aws.tray_app.source.job.JobStatus;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.model.Task;
import com.amazon.aws.tray_app.source.task.model.TaskStatus;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.source.benchmark.BaselineBenchmarkService;
import com.amazon.aws.tray_app.source.task.result.ResultMergeService;
import com.amazon.aws.tray_app.worker.event.LocalWorkAvailableEvent;
import com.amazon.aws.tray_app.worker.result.QueryResult;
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

class TaskAssignmentServiceTest {

    private TaskAssignmentService taskAssignmentService;
    private ApplicationEventPublisher eventPublisher;
    private Job job;

    @BeforeEach
    void setUp() {
        eventPublisher = mock(ApplicationEventPublisher.class);
        taskAssignmentService = newTaskAssignmentService(eventPublisher);
        job = new Job(UUID.randomUUID(), Path.of("data.csv"), new ChunkBoundary(0, 1), schema(),
                "SELECT * FROM partial_results", JobStatus.RUNNING, List.of(
                new Task(UUID.randomUUID(), new ChunkBoundary(1, 10), "SELECT * FROM data", null),
                new Task(UUID.randomUUID(), new ChunkBoundary(10, 20), "SELECT * FROM data", null)
        ), 0);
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
        assertThat(taskStatuses()).containsExactlyInAnyOrder(TaskStatus.ASSIGNED, TaskStatus.PENDING);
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
        TaskAssignmentService emptyService = newTaskAssignmentService(eventPublisher);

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
        Job failingJob = new Job(UUID.randomUUID(), Path.of("data.csv"), new ChunkBoundary(0, 1), schema(),
                "SELECT missing_column FROM partial_results", JobStatus.RUNNING, List.of(
                new Task(UUID.randomUUID(), new ChunkBoundary(1, 10), "SELECT * FROM data", null),
                new Task(UUID.randomUUID(), new ChunkBoundary(10, 20), "SELECT * FROM data", null)
        ), 0);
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
        job.markFailed();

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

    private static TaskAssignmentService newTaskAssignmentService(ApplicationEventPublisher eventPublisher) {
        TaskResultRecorder taskResultRecorder = new TaskResultRecorder(
                new ResultMergeService(),
                eventPublisher,
                new JobBenchmarkReporter(
                        mock(TaskMetricsCollector.class),
                        mock(BaselineBenchmarkService.class)));
        return new TaskAssignmentService(taskResultRecorder, eventPublisher, Duration.ofSeconds(10));
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(new ColumnDefinition("value", "INTEGER")));
    }
}

