package com.amazon.aws.tray_app.source.task.reservation;

import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.task.model.Task;
import com.amazon.aws.tray_app.source.task.model.TaskStatus;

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
        return reserveNextTask(workerId, assignedAt, false);
    }

    public Optional<AssignedTask> reserveNextTask(UUID workerId,
                                                  Instant assignedAt,
                                                  boolean local) {
        if (activeJob == null) {
            return Optional.empty();
        }

        Task task = pendingTasks.poll();
        if (task == null) {
            return Optional.empty();
        }

        if (!assignTo(task, workerId, assignedAt, local)) {
            pendingTasks.offer(task);
            return Optional.empty();
        }

        assignedTasksByTime.offer(task);
        assignedTasksById.put(task.taskId(), task);
        return Optional.of(new AssignedTask(activeJob, task));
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
