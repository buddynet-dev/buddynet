package com.amazon.aws.tray_app.source.job;

import com.amazon.aws.tray_app.source.task.Task;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Represents a distributed processing job and its lifecycle status.
 */
public class Job {

    private final UUID jobId;
    private final Path filePath;
    private final String combineSql;
    private final List<Task> tasks;

    private volatile JobStatus status;

    public Job(UUID jobId, Path filePath, String combineSql, JobStatus status, List<Task> tasks) {
        this.jobId = jobId;
        this.filePath = filePath;
        this.combineSql = combineSql;
        this.status = status;
        this.tasks = Collections.unmodifiableList(tasks);
    }

    public UUID jobId() { return jobId; }
    public Path filePath() { return filePath; }
    public String combineSql() { return combineSql; }
    public List<Task> tasks() { return tasks; }
    public JobStatus status() { return status; }

    public void markCompleted() {
        this.status = JobStatus.COMPLETED;
    }

    public void markFailed() {
        this.status = JobStatus.FAILED;
    }

    @Override
    public String toString() {
        return "Job{jobId=" + jobId +
               ", status=" + status +
               ", tasks=" + tasks.size() + "}";
    }
}
