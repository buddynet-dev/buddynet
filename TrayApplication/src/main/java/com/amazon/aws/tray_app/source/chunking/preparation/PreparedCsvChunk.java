package com.amazon.aws.tray_app.source.chunking.preparation;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkId;
import java.nio.file.Path;
import java.util.Objects;

/**
 * A materialized CSV task input containing the shared header and one payload range.
 */
public record PreparedCsvChunk(
        StagingChunkId id,
        ChunkBoundary boundary,
        Path chunkFile,
        long sizeBytes
) {
    public PreparedCsvChunk {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(boundary, "boundary");
        Objects.requireNonNull(chunkFile, "chunkFile");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
    }
}
