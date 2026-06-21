package com.amazon.aws.tray_app.source.chunking.staging;

import java.util.Objects;
import java.util.UUID;

/**
 * Stable identity of one logical chunk within a selected file generation.
 *
 * <p>The identity does not describe how the chunk is stored. A future worker
 * cache may map it to an individual file, a shared file range, or another
 * storage layout without changing task identity.</p>
 */
public record StagingChunkId(
        UUID fileId,
        UUID generationId,
        int chunkIndex
) {
    public StagingChunkId {
        Objects.requireNonNull(fileId, "fileId");
        Objects.requireNonNull(generationId, "generationId");
        if (chunkIndex < 0) {
            throw new IllegalArgumentException("chunkIndex must not be negative");
        }
    }
}
