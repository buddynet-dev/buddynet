package com.amazon.aws.tray_app.worker.assignment;

import com.amazon.aws.tray_app.source.schema.CsvSchema;

import java.nio.file.Path;
import java.util.UUID;

/**
 * Task assignment claimed by this worker, including the downloaded CSV chunk to execute.
 */
public record WorkerTaskAssignment(
        UUID taskId,
        UUID jobId,
        String perChunkSql,
        CsvSchema schema,
        Path chunkFile,
        long pollNanos,
        long downloadNanos,
        long downloadedBytes,
        long wireBytes,
        long claimResponseNanos,
        long metadataDecodeNanos,
        long remoteTempCreateNanos,
        long remoteChunkCopyNanos
) {
    public WorkerTaskAssignment(UUID taskId,
                                UUID jobId,
                                String perChunkSql,
                                CsvSchema schema,
                                Path chunkFile) {
        this(taskId, jobId, perChunkSql, schema, chunkFile, 0, 0, 0, 0, 0, 0, 0, 0);
    }
}
