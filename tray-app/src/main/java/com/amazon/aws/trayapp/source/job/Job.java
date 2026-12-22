package com.amazon.aws.trayapp.source.job;

import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;
import com.amazon.aws.trayapp.source.query.dto.ResultTransportFormat;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import com.amazon.aws.trayapp.source.task.model.Task;

import java.nio.file.Path;
import java.time.Instant;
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
    private final ResultTransportFormat resultTransportFormat;
    private final List<Task> tasks;
    private final long chunkSizeBytes;
    private final boolean localOnly;
    private final Instant startedAt;

    private volatile JobStatus status;
    private volatile String failureReason;

    public Job(UUID jobId,
               Path filePath,
               ChunkBoundary headerBoundary,
               CsvSchema schema,
               String combineSql,
               ResultTransportFormat resultTransportFormat,
               JobStatus status,
               List<Task> tasks,
               long chunkSizeBytes) {
        this(jobId, filePath, headerBoundary, schema, combineSql, resultTransportFormat,
                status, tasks, chunkSizeBytes, false);
    }

    public Job(UUID jobId,
               Path filePath,
               ChunkBoundary headerBoundary,
               CsvSchema schema,
               String combineSql,
               ResultTransportFormat resultTransportFormat,
               JobStatus status,
               List<Task> tasks,
               long chunkSizeBytes,
               boolean localOnly) {
        this.jobId = jobId;
        this.filePath = filePath;
        this.headerBoundary = headerBoundary;
        this.schema = schema;
        this.combineSql = combineSql;
        this.resultTransportFormat = resultTransportFormat;
        this.status = status;
        this.tasks = List.copyOf(tasks);
        this.chunkSizeBytes = chunkSizeBytes;
        this.localOnly = localOnly;
        this.startedAt = Instant.now();
    }

    public UUID jobId() { return jobId; }
    public Path filePath() { return filePath; }
    public ChunkBoundary headerBoundary() { return headerBoundary; }
    public CsvSchema schema() { return schema; }
    public String combineSql() { return combineSql; }
    public ResultTransportFormat resultTransportFormat() { return resultTransportFormat; }
    public List<Task> tasks() { return tasks; }
    public long chunkSizeBytes() { return chunkSizeBytes; }
    /** Whether the job must never leave this machine. */
    public boolean localOnly() { return localOnly; }
    public Instant startedAt() { return startedAt; }
    public JobStatus status() { return status; }

    public void markCompleted() {
        this.status = JobStatus.COMPLETED;
    }

    public String failureReason() { return failureReason; }

    public void markFailed(String reason) {
        this.failureReason = reason;
        this.status = JobStatus.FAILED;
    }

    public void markCanceled() {
        this.status = JobStatus.CANCELED;
    }

    @Override
    public String toString() {
        return "Job{jobId=" + jobId +
               ", status=" + status +
               ", tasks=" + tasks.size() + "}";
    }
}
