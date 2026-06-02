package com.amazon.aws.tray_app.source.task.reservation;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobStatus;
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

class TaskReservationStoreTest {

    @Test
    void reserveNextTask_assignsPendingTaskToWorker() {
        TaskReservationStore store = new TaskReservationStore();
        Job job = jobWithTasks(2);
        UUID workerId = UUID.randomUUID();
        Instant assignedAt = Instant.parse("2026-06-01T10:00:00Z");

        store.start(job);

        TaskReservation reservation = store.reserveNextTask(workerId, assignedAt).orElseThrow();

        assertThat(reservation.job()).isSameAs(job);
        assertThat(reservation.task().status()).isEqualTo(TaskStatus.ASSIGNED);
        assertThat(reservation.task().assignedWorkerId()).isEqualTo(workerId);
        assertThat(reservation.task().assignedAt()).isEqualTo(assignedAt);
        assertThat(store.assignedTask(reservation.task().taskId())).containsSame(reservation.task());
    }

    @Test
    void releaseAssignedTask_requiresOwningWorker() {
        TaskReservationStore store = new TaskReservationStore();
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
        TaskReservationStore store = new TaskReservationStore();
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
        TaskReservationStore store = new TaskReservationStore();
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
        return new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                schema(),
                "SELECT * FROM partial_results",
                JobStatus.RUNNING,
                tasks(taskCount));
    }

    private static List<Task> tasks(int taskCount) {
        return java.util.stream.IntStream.range(0, taskCount)
                .mapToObj(index -> new Task(
                        UUID.randomUUID(),
                        new ChunkBoundary(index + 1L, index + 2L),
                        "SELECT * FROM data"))
                .toList();
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(new ColumnDefinition("value", "INTEGER")));
    }
}
