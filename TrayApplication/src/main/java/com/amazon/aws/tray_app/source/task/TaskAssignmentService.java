package com.amazon.aws.tray_app.source.task;

import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.worker.LocalWorkAvailableEvent;
import com.amazon.aws.tray_app.worker.result.QueryResult;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Iterator;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.UUID;

/**
 * Owns local task queues for the active job, including assignment, completion, and timeout retry.
 */
@Service
public class TaskAssignmentService {

    private Job activeJob;
    private final Queue<Task> unassignedTasks = new ArrayDeque<>();
    private final Queue<Task> assignedTasks = new PriorityQueue<>(
            Comparator.comparing(Task::assignedAt, Comparator.nullsLast(Comparator.naturalOrder()))
    );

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
        activeJob = job;
        unassignedTasks.clear();
        assignedTasks.clear();
        unassignedTasks.addAll(job.tasks());
        resultMergeService.start();
    }

    public synchronized Optional<TaskAssignmentResponse> assignNextTask(UUID workerId) {
        if (activeJob == null) {
            return Optional.empty();
        }

        Task task = unassignedTasks.poll();
        if (task == null) {
            return Optional.empty();
        }

        if (!assignTo(task, workerId)) {
            unassignedTasks.offer(task);
            return Optional.empty();
        }

        assignedTasks.offer(task);
        return Optional.of(toAssignmentResponse(activeJob, task));
    }

    synchronized Optional<Task> releaseAssignedTask(UUID taskId, UUID workerId) {
        Iterator<Task> iterator = assignedTasks.iterator();
        while (iterator.hasNext()) {
            Task task = iterator.next();
            if (!task.taskId().equals(taskId) || !workerId.equals(task.assignedWorkerId())) {
                continue;
            }

            iterator.remove();
            return Optional.of(task);
        }

        return Optional.empty();
    }

    public synchronized boolean recordTaskResult(UUID taskId, UUID workerId, QueryResult result) {
        return releaseAssignedTask(taskId, workerId)
                .map(task -> {
                    task.markCompleted();
                    resultMergeService.addPartialResult(taskId, result);
                    completeJobIfDone();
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
        int requeuedTasks = 0;
        while (oldestAssignedTaskWasAssignedBefore(assignedBefore)) {
            Task task = assignedTasks.poll();
            task.markPending();
            unassignedTasks.offer(task);
            requeuedTasks++;
        }
        return requeuedTasks;
    }

    private boolean assignTo(Task task, UUID workerId) {
        if (task.status() != TaskStatus.PENDING) {
            return false;
        }

        task.markAssigned(workerId, Instant.now());
        return true;
    }

    private TaskAssignmentResponse toAssignmentResponse(Job job, Task task) {
        return new TaskAssignmentResponse(
                task.taskId(),
                job.jobId(),
                task.chunk().startByte(),
                task.chunk().endByte(),
                task.perChunkSql(),
                job.filePath().toString()
        );
    }

    private boolean oldestAssignedTaskWasAssignedBefore(Instant assignedBefore) {
        if (assignedTasks.isEmpty()) {
            return false;
        }

        Task task = assignedTasks.peek();
        return task.assignedAt() != null
                && task.assignedAt().isBefore(assignedBefore);
    }

    private void completeJobIfDone() {
        if (activeJob != null
                && !activeJob.tasks().isEmpty()
                && resultMergeService.partialResultCount() == activeJob.tasks().size()) {
            try {
                resultMergeService.merge(activeJob.combineSql());
                activeJob.markCompleted();
            } catch (RuntimeException e) {
                activeJob.markFailed();
                throw e;
            }
        }
    }

}
