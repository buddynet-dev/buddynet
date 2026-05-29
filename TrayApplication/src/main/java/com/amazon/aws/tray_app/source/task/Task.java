package com.amazon.aws.tray_app.source.task;

import com.amazon.aws.tray_app.source.chunking.Chunk;

import java.time.Instant;
import java.util.UUID;

/**
 * Represents a unit of work within a Job. Mutable so that assignment state
 * can be updated in place by the timeout checker and HTTP request threads.
 *
 * Immutable fields (set at creation, never change):
 *   taskId, chunk, perChunkSql
 *
 * Mutable volatile fields (updated on claim, heartbeat, timeout, completion):
 *   status, assignedWorkerId, assignedAt
 */
public class Task {

    // Immutable
    private final UUID taskId;
    private final Chunk chunk;
    private final String perChunkSql;

    // Mutable — volatile for safe concurrent access across HTTP and timeout threads
    private volatile TaskStatus status;
    private volatile UUID assignedWorkerId;
    private volatile Instant assignedAt;

    public Task(UUID taskId, Chunk chunk, String perChunkSql) {
        this.taskId = taskId;
        this.chunk = chunk;
        this.perChunkSql = perChunkSql;
        this.status = TaskStatus.PENDING;
        this.assignedWorkerId = null;
        this.assignedAt = null;
    }

    // ── Getters ──────────────────────────────────────────────────────────────

    public UUID taskId() { return taskId; }
    public Chunk chunk() { return chunk; }
    public String perChunkSql() { return perChunkSql; }
    public TaskStatus status() { return status; }
    public UUID assignedWorkerId() { return assignedWorkerId; }
    public Instant assignedAt() { return assignedAt; }

    // ── State transitions ─────────────────────────────────────────────────────

    /**
     * Called when a worker claims this task.
     * Sets status=ASSIGNED, records the worker and the claim timestamp.
     */
    public synchronized void assign(UUID workerId) {
        this.status = TaskStatus.ASSIGNED;
        this.assignedWorkerId = workerId;
        this.assignedAt = Instant.now();
    }

    /**
     * Called on each worker heartbeat to refresh the lease timestamp.
     * Prevents the timeout checker from reclaiming an in-progress task.
     */
    public void refreshHeartbeat() {
        this.assignedAt = Instant.now();
    }

    /**
     * Called when a task times out (no heartbeat within the lease window).
     * Resets the task back to PENDING so another worker can claim it.
     */
    public synchronized void reset() {
        this.status = TaskStatus.PENDING;
        this.assignedWorkerId = null;
        this.assignedAt = null;
    }

    /**
     * Called when the worker successfully completes the task.
     */
    public void complete() {
        this.status = TaskStatus.COMPLETED;
    }

    /**
     * Called when the worker reports failure or cannot complete the task.
     */
    public void fail() {
        this.status = TaskStatus.FAILED;
    }

    @Override
    public String toString() {
        return "Task{taskId=" + taskId +
               ", status=" + status +
               ", assignedWorkerId=" + assignedWorkerId +
               ", assignedAt=" + assignedAt + "}";
    }
}
