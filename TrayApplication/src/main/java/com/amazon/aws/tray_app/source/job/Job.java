package com.amazon.aws.tray_app.source.job;

import com.amazon.aws.tray_app.source.task.Task;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Represents a distributed processing job. Mutable so that status can be
 * updated in place when all tasks complete or the job fails.
 *
 * Immutable fields (set at creation, never change):
 *   jobId, filePath, combineSql, tasks
 *
 * Mutable volatile field:
 *   status — transitions RUNNING → COMPLETED or FAILED
 */
public class Job {

    // Immutable
    private final UUID jobId;
    private final Path filePath;
    private final String combineSql;
    private final List<Task> tasks;

    // Mutable
    private volatile JobStatus status;

    public Job(UUID jobId, Path filePath, String combineSql, JobStatus status, List<Task> tasks) {
        this.jobId = jobId;
        this.filePath = filePath;
        this.combineSql = combineSql;
        this.status = status;
        this.tasks = Collections.unmodifiableList(tasks);
    }

    // ── Getters ──────────────────────────────────────────────────────────────

    public UUID jobId() { return jobId; }
    public Path filePath() { return filePath; }
    public String combineSql() { return combineSql; }
    public List<Task> tasks() { return tasks; }
    public JobStatus status() { return status; }

    // ── State transitions ─────────────────────────────────────────────────────

    /**
     * Called when all tasks have completed successfully.
     */
    public void complete() {
        this.status = JobStatus.COMPLETED;
    }

    /**
     * Called when the job cannot be completed (e.g. unrecoverable task failure).
     */
    public void fail() {
        this.status = JobStatus.FAILED;
    }

    @Override
    public String toString() {
        return "Job{jobId=" + jobId +
               ", status=" + status +
               ", tasks=" + tasks.size() + "}";
    }
}
