package com.amazon.aws.trayapp.source.task.reservation;

import com.amazon.aws.trayapp.source.job.Job;
import com.amazon.aws.trayapp.source.task.model.Task;
import com.amazon.aws.trayapp.source.task.model.TaskStatus;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Owns the in-memory task queues for the active source job.
 *
 * <p>The service layer decides when work should be assigned, retried, or
 * completed. This store only tracks which tasks are still pending and which
 * worker currently owns each assigned task.</p>
 */
public class InMemoryTaskQueue {

    private Job activeJob;
    private final Queue<Task> pendingTasks = new ArrayDeque<>();
    private final Queue<Task> assignedTasksByTime = new PriorityQueue<>(
            Comparator.comparing(Task::assignedAt, Comparator.nullsLast(Comparator.naturalOrder()))
    );
    private final Map<UUID, Task> assignedTasksById = new HashMap<>();

    public void start(Job job) {
        activeJob = job;
        pendingTasks.clear();
        assignedTasksByTime.clear();
        assignedTasksById.clear();
        pendingTasks.addAll(job.tasks());
    }

    public Optional<Job> activeJob() {
        return Optional.ofNullable(activeJob);
    }

    public int pendingTaskCount() {
        return pendingTasks.size();
    }

    public int assignedTaskCount() {
        return assignedTasksById.size();
    }

    public boolean clearActiveJob(UUID jobId) {
        if (activeJob == null || !activeJob.jobId().equals(jobId)) {
            return false;
        }

        activeJob = null;
        pendingTasks.clear();
        assignedTasksByTime.clear();
        assignedTasksById.clear();
        return true;
    }

    public Optional<AssignedTask> reserveNextTask(UUID workerId, Instant assignedAt) {
        if (activeJob == null) {
            return Optional.empty();
        }

        return assignNextAvailableTask(
                workerId,
                assignedAt,
                false,
                task -> false,
                task -> true);
    }

    public Optional<AssignedTask> reserveNextLocalTask(UUID workerId,
                                                       Instant assignedAt,
                                                       Predicate<Task> fallbackTask) {
        if (activeJob == null) {
            return Optional.empty();
        }

        return assignNextAvailableTask(
                workerId,
                assignedAt,
                true,
                Task::sourceOwned,
                fallbackTask);
    }

    public Optional<AssignedTask> reserveNextRemoteTask(UUID workerId,
                                                         Instant assignedAt,
                                                         Predicate<Task> preferredTask,
                                                         Predicate<Task> availableTask,
                                                         boolean localWorkerEnabled) {
        if (activeJob == null) {
            return Optional.empty();
        }

        Predicate<Task> ownershipEligibleTask = localWorkerEnabled
                ? task -> !task.sourceOwned()
                : task -> true;
        Predicate<Task> eligibleTask =
                task -> ownershipEligibleTask.test(task) && availableTask.test(task);
        return assignNextAvailableTask(
                workerId,
                assignedAt,
                false,
                task -> eligibleTask.test(task) && preferredTask.test(task),
                eligibleTask);
    }

    private Optional<AssignedTask> assignNextAvailableTask(UUID workerId,
                                                           Instant assignedAt,
                                                           boolean local,
                                                           Predicate<Task> preferredTask,
                                                           Predicate<Task> eligibleTask) {
        Task task = removeFirstMatching(preferredTask)
                .or(() -> removeFirstMatching(eligibleTask))
                .orElse(null);
        if (task == null) {
            return Optional.empty();
        }

        if (!assignTo(task, workerId, assignedAt, local)) {
            pendingTasks.offer(task);
            return Optional.empty();
        }

        if (!local) {
            // Only remote workers can disappear. Timing out a task the source is still
            // running would discard its result and start the same query again.
            assignedTasksByTime.offer(task);
        }
        assignedTasksById.put(task.taskId(), task);
        return Optional.of(new AssignedTask(activeJob, task));
    }

    private Optional<Task> removeFirstMatching(Predicate<Task> predicate) {
        var iterator = pendingTasks.iterator();
        while (iterator.hasNext()) {
            Task task = iterator.next();
            if (predicate.test(task)) {
                iterator.remove();
                return Optional.of(task);
            }
        }
        return Optional.empty();
    }

    public Optional<Task> assignedTask(UUID taskId) {
        return Optional.ofNullable(assignedTasksById.get(taskId));
    }

    public Optional<Task> releaseAssignedTask(UUID taskId, UUID workerId) {
        Task task = assignedTasksById.get(taskId);
        if (task == null || !workerId.equals(task.assignedWorkerId())) {
            return Optional.empty();
        }

        assignedTasksById.remove(taskId);
        return Optional.of(task);
    }

    public void requeueReleasedTask(Task task) {
        task.markPending();
        pendingTasks.offer(task);
    }

    public List<Task> requeueTasksAssignedBefore(Instant assignedBefore) {
        List<Task> requeuedTasks = new ArrayList<>();
        Task task = oldestAssignedTaskAssignedBefore(assignedBefore);
        while (task != null) {
            assignedTasksById.remove(task.taskId());
            requeueReleasedTask(task);
            requeuedTasks.add(task);
            task = oldestAssignedTaskAssignedBefore(assignedBefore);
        }
        return requeuedTasks;
    }

    private boolean assignTo(Task task,
                             UUID workerId,
                             Instant assignedAt,
                             boolean local) {
        if (task.status() != TaskStatus.PENDING) {
            return false;
        }

        task.markAssigned(workerId, assignedAt, local);
        return true;
    }

    private Task oldestAssignedTaskAssignedBefore(Instant assignedBefore) {
        while (!assignedTasksByTime.isEmpty()) {
            Task task = assignedTasksByTime.peek();
            // Completed or released tasks remain in the priority queue until they reach the head.
            if (assignedTasksById.get(task.taskId()) != task) {
                assignedTasksByTime.poll();
                continue;
            }

            if (task.assignedAt() != null && task.assignedAt().isBefore(assignedBefore)) {
                assignedTasksByTime.poll();
                return task;
            }

            return null;
        }

        return null;
    }
}
