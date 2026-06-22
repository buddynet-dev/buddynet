package com.amazon.aws.tray_app.source.task.reservation;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobStatus;
import com.amazon.aws.tray_app.source.query.dto.ResultTransportFormat;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.model.Task;
import com.amazon.aws.tray_app.source.task.model.TaskStatus;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryTaskQueueTest {

    @Test
    void reserveNextTask_assignsPendingTaskToWorker() {
        InMemoryTaskQueue store = new InMemoryTaskQueue();
        Job job = jobWithTasks(2);
        UUID workerId = UUID.randomUUID();
        Instant assignedAt = Instant.parse("2026-06-01T10:00:00Z");

        store.start(job);

        AssignedTask assignment = store.reserveNextTask(workerId, assignedAt).orElseThrow();

        assertThat(assignment.job()).isSameAs(job);
        assertThat(assignment.task().status()).isEqualTo(TaskStatus.ASSIGNED);
        assertThat(assignment.task().assignedWorkerId()).isEqualTo(workerId);
        assertThat(assignment.task().assignedAt()).isEqualTo(assignedAt);
        assertThat(store.assignedTask(assignment.task().taskId())).containsSame(assignment.task());
    }

    @Test
    void reserveNextTask_localClaimPrefersSourceOwnedTasks() {
        InMemoryTaskQueue store = new InMemoryTaskQueue();
        Task remoteTask = task(0, false);
        Task localTask = task(1, true);
        Job job = jobWithTasks(List.of(remoteTask, localTask));
        store.start(job);

        AssignedTask assignment = store.reserveNextLocalTask(
                UUID.randomUUID(),
                Instant.now(),
                task -> true).orElseThrow();

        assertThat(assignment.task()).isSameAs(localTask);
        assertThat(localTask.assignedLocally()).isTrue();
        assertThat(remoteTask.status()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void reserveNextLocalTask_skipsFallbackTaskRejectedByOwnershipPredicate() {
        InMemoryTaskQueue store = new InMemoryTaskQueue();
        Task remoteTask = task(0, false);
        store.start(jobWithTasks(List.of(remoteTask)));

        assertThat(store.reserveNextLocalTask(
                UUID.randomUUID(),
                Instant.now(),
                task -> false)).isEmpty();
        assertThat(remoteTask.status()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void reserveNextRemoteTask_skipsSourceOwnedTasksWhenLocalWorkerIsEnabled() {
        InMemoryTaskQueue store = new InMemoryTaskQueue();
        Task localTask = task(0, true);
        Task remoteTask = task(1, false);
        Job job = jobWithTasks(List.of(localTask, remoteTask));
        store.start(job);

        AssignedTask assignment = store.reserveNextRemoteTask(
                UUID.randomUUID(),
                Instant.now(),
                task -> false,
                task -> true,
                true).orElseThrow();

        assertThat(assignment.task()).isSameAs(remoteTask);
        assertThat(localTask.status()).isEqualTo(TaskStatus.PENDING);
        assertThat(store.reserveNextRemoteTask(
                UUID.randomUUID(),
                Instant.now(),
                task -> false,
                task -> true,
                true)).isEmpty();
    }

    @Test
    void reserveNextRemoteTask_canClaimSourceOwnedTasksWhenLocalWorkerIsDisabled() {
        InMemoryTaskQueue store = new InMemoryTaskQueue();
        Task localTask = task(0, true);
        Job job = jobWithTasks(List.of(localTask));
        store.start(job);

        AssignedTask assignment = store.reserveNextRemoteTask(
                UUID.randomUUID(),
                Instant.now(),
                task -> false,
                task -> true,
                false).orElseThrow();

        assertThat(assignment.task()).isSameAs(localTask);
    }

    @Test
    void reserveNextRemoteTask_skipsTaskRejectedByOwnershipPredicate() {
        InMemoryTaskQueue store = new InMemoryTaskQueue();
        Task protectedTask = task(0, false);
        Task availableTask = task(1, false);
        store.start(jobWithTasks(List.of(protectedTask, availableTask)));

        AssignedTask assignment = store.reserveNextRemoteTask(
                UUID.randomUUID(),
                Instant.now(),
                task -> false,
                task -> task == availableTask,
                true).orElseThrow();

        assertThat(assignment.task()).isSameAs(availableTask);
        assertThat(protectedTask.status()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void releaseAssignedTask_requiresOwningWorker() {
        InMemoryTaskQueue store = new InMemoryTaskQueue();
        Job job = jobWithTasks(1);
        UUID owner = UUID.randomUUID();

        store.start(job);
        Task task = store.reserveNextTask(owner, Instant.now()).orElseThrow().task();

        assertThat(store.releaseAssignedTask(task.taskId(), UUID.randomUUID())).isEmpty();
        assertThat(store.assignedTask(task.taskId())).containsSame(task);

        assertThat(store.releaseAssignedTask(task.taskId(), owner)).containsSame(task);
        assertThat(store.assignedTask(task.taskId())).isEmpty();
    }

    @Test
    void requeueTasksAssignedBefore_movesExpiredTasksBehindWaitingTasks() {
        InMemoryTaskQueue store = new InMemoryTaskQueue();
        Job job = jobWithTasks(2);

        store.start(job);
        Task timedOutTask = store.reserveNextTask(
                UUID.randomUUID(),
                Instant.parse("2026-06-01T10:00:00Z")).orElseThrow().task();

        List<Task> requeuedTasks = store.requeueTasksAssignedBefore(Instant.parse("2026-06-01T10:00:01Z"));

        assertThat(requeuedTasks).containsExactly(timedOutTask);
        assertThat(timedOutTask.status()).isEqualTo(TaskStatus.PENDING);

        Task waitingTask = store.reserveNextTask(UUID.randomUUID(), Instant.now()).orElseThrow().task();
        Task retriedTask = store.reserveNextTask(UUID.randomUUID(), Instant.now()).orElseThrow().task();

        assertThat(waitingTask.taskId()).isNotEqualTo(timedOutTask.taskId());
        assertThat(retriedTask.taskId()).isEqualTo(timedOutTask.taskId());
    }

    @Test
    void requeueTasksAssignedBefore_ignoresReleasedQueueEntries() {
        InMemoryTaskQueue store = new InMemoryTaskQueue();
        Job job = jobWithTasks(2);
        UUID workerId = UUID.randomUUID();

        store.start(job);
        Task releasedTask = store.reserveNextTask(
                workerId,
                Instant.parse("2026-06-01T10:00:00Z")).orElseThrow().task();
        Task liveTask = store.reserveNextTask(
                UUID.randomUUID(),
                Instant.parse("2026-06-01T10:00:02Z")).orElseThrow().task();

        store.releaseAssignedTask(releasedTask.taskId(), workerId);

        List<Task> requeuedTasks = store.requeueTasksAssignedBefore(Instant.parse("2026-06-01T10:00:01Z"));

        assertThat(requeuedTasks).isEmpty();
        assertThat(liveTask.status()).isEqualTo(TaskStatus.ASSIGNED);
    }

    private static Job jobWithTasks(int taskCount) {
        return jobWithTasks(tasks(taskCount));
    }

    private static Job jobWithTasks(List<Task> tasks) {
        return new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                tasks,
                0);
    }

    private static List<Task> tasks(int taskCount) {
        return java.util.stream.IntStream.range(0, taskCount)
                .mapToObj(index -> task(index, false))
                .toList();
    }

    private static Task task(int index, boolean sourceOwned) {
        return new Task(
                UUID.randomUUID(),
                new ChunkBoundary(index + 1L, index + 2L),
                "SELECT * FROM data",
                null,
                null,
                sourceOwned);
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(new ColumnDefinition("value", "INTEGER")));
    }
}
