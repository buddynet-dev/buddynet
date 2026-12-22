package com.amazon.aws.trayapp.source.chunking.staging;

import java.util.Objects;
import java.util.UUID;

/**
 * Stable identity of one logical chunk within a selected file generation. It says
 * nothing about where or how a node stores the chunk.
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
