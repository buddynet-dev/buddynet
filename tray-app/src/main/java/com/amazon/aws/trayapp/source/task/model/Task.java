package com.amazon.aws.trayapp.source.task.model;

import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;
import com.amazon.aws.trayapp.source.chunking.staging.StagingChunkId;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Represents one executable chunk of a source job and tracks its worker ownership.
 */
public class Task {

    private final UUID taskId;
    private final ChunkBoundary chunkBoundary;
    // Null when the task should be materialized from the source byte ranges.
    private final Path preparedChunkFile;
    private final String perChunkSql;
    private final StagingChunkId stagingChunkId;
    private final boolean sourceOwned;

    private volatile TaskStatus status;
    private volatile UUID assignedWorkerId;
    private volatile Instant assignedAt;
    private volatile boolean assignedLocally;
    private volatile int attempts;

    public Task(UUID taskId,
                ChunkBoundary chunkBoundary,
                String perChunkSql,
                Path preparedChunkFile,
                StagingChunkId stagingChunkId,
                boolean sourceOwned) {
        this.taskId = Objects.requireNonNull(taskId, "taskId");
        this.chunkBoundary = Objects.requireNonNull(chunkBoundary, "chunkBoundary");
        this.preparedChunkFile = preparedChunkFile;
        this.perChunkSql = Objects.requireNonNull(perChunkSql, "perChunkSql");
        this.stagingChunkId = stagingChunkId;
        this.sourceOwned = sourceOwned;
        this.status = TaskStatus.PENDING;
        this.assignedWorkerId = null;
        this.assignedAt = null;
        this.assignedLocally = false;
    }

    public UUID taskId() { return taskId; }
    public ChunkBoundary chunkBoundary() { return chunkBoundary; }
    public Path preparedChunkFile() { return preparedChunkFile; }
    public String perChunkSql() { return perChunkSql; }
    public StagingChunkId stagingChunkId() { return stagingChunkId; }
    public boolean sourceOwned() { return sourceOwned; }
    public TaskStatus status() { return status; }
    public UUID assignedWorkerId() { return assignedWorkerId; }
    public Instant assignedAt() { return assignedAt; }
    public boolean assignedLocally() { return assignedLocally; }
    public int attempts() { return attempts; }

    public void markAssigned(UUID workerId, Instant assignedAt, boolean local) {
        this.attempts++;
        this.status = TaskStatus.ASSIGNED;
        this.assignedWorkerId = workerId;
        this.assignedAt = assignedAt;
        this.assignedLocally = local;
    }

    public void markPending() {
        this.status = TaskStatus.PENDING;
        this.assignedWorkerId = null;
        this.assignedAt = null;
        this.assignedLocally = false;
    }

    public void markCompleted() {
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
