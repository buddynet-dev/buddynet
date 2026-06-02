package com.amazon.aws.tray_app.source.job;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.model.Task;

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
    private final ChunkBoundary headerBoundary;
    private final CsvSchema schema;
    private final String combineSql;
    private final List<Task> tasks;

    private volatile JobStatus status;

    public Job(UUID jobId,
               Path filePath,
               ChunkBoundary headerBoundary,
               CsvSchema schema,
               String combineSql,
               JobStatus status,
               List<Task> tasks) {
        this.jobId = jobId;
        this.filePath = filePath;
        this.headerBoundary = headerBoundary;
        this.schema = schema;
        this.combineSql = combineSql;
        this.status = status;
        this.tasks = Collections.unmodifiableList(tasks);
    }

    public UUID jobId() { return jobId; }
    public Path filePath() { return filePath; }
    public ChunkBoundary headerBoundary() { return headerBoundary; }
    public CsvSchema schema() { return schema; }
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
