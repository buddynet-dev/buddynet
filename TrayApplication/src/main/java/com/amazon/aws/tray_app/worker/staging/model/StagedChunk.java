package com.amazon.aws.tray_app.worker.staging.model;

import java.nio.file.Path;
import java.util.Objects;

/**
 * A fully decoded chunk that is ready for local DuckDB execution.
 */
public record StagedChunk(
        StagedChunkKey key,
        Path chunkFile,
        long sizeBytes
) {
    public StagedChunk {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(chunkFile, "chunkFile");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
    }
}
