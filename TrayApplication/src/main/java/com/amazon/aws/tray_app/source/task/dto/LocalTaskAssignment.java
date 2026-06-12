package com.amazon.aws.tray_app.source.task.dto;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.schema.CsvSchema;

import java.nio.file.Path;
import java.util.UUID;

/**
 * Internal assignment payload used when this node executes one of its own
 * source-job tasks.
 */
public record LocalTaskAssignment(
        UUID taskId,
        UUID jobId,
        Path sourceFile,
        ChunkBoundary headerBoundary,
        ChunkBoundary chunkBoundary,
        Path preparedChunkFile,
        CsvSchema schema,
        String perChunkSql
) {
}
