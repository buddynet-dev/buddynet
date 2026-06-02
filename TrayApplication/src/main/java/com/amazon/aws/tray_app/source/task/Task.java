package com.amazon.aws.tray_app.source.task;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;

import java.time.Instant;
import java.util.UUID;

/**
 * Represents a unit of work within a Job.
 */
public class Task {

    private final UUID taskId;
    private final ChunkBoundary chunkBoundary;
    private final String perChunkSql;

    private volatile TaskStatus status;
    private volatile UUID assignedWorkerId;
    private volatile Instant assignedAt;

    public Task(UUID taskId, ChunkBoundary chunkBoundary, String perChunkSql) {
        this.taskId = taskId;
        this.chunkBoundary = chunkBoundary;
        this.perChunkSql = perChunkSql;
        this.status = TaskStatus.PENDING;
        this.assignedWorkerId = null;
        this.assignedAt = null;
    }

    public UUID taskId() { return taskId; }
    public ChunkBoundary chunkBoundary() { return chunkBoundary; }
    public String perChunkSql() { return perChunkSql; }
    public TaskStatus status() { return status; }
    public UUID assignedWorkerId() { return assignedWorkerId; }
    public Instant assignedAt() { return assignedAt; }

    void markAssigned(UUID workerId, Instant assignedAt) {
        this.status = TaskStatus.ASSIGNED;
        this.assignedWorkerId = workerId;
        this.assignedAt = assignedAt;
    }

    void markPending() {
        this.status = TaskStatus.PENDING;
        this.assignedWorkerId = null;
        this.assignedAt = null;
    }

    void markCompleted() {
        this.status = TaskStatus.COMPLETED;
    }

    @Override
    public String toString() {
        return "Task{taskId=" + taskId +
               ", status=" + status +
               ", assignedWorkerId=" + assignedWorkerId +
               ", assignedAt=" + assignedAt + "}";
    }
}
