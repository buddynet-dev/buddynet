package com.amazon.aws.tray_app.source.chunking.preparation;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Stable chunk boundaries and generation identity established before copying.
 */
public record PreparedCsvChunkPlan(
        UUID fileId,
        UUID generationId,
        ChunkBoundary headerBoundary,
        List<ChunkBoundary> chunkBoundaries,
        int sourceOwnedChunks
) {
    public PreparedCsvChunkPlan {
        Objects.requireNonNull(fileId, "fileId");
        Objects.requireNonNull(generationId, "generationId");
        Objects.requireNonNull(headerBoundary, "headerBoundary");
        Objects.requireNonNull(chunkBoundaries, "chunkBoundaries");
        chunkBoundaries = List.copyOf(chunkBoundaries);
        if (sourceOwnedChunks < 0 || sourceOwnedChunks > chunkBoundaries.size()) {
            throw new IllegalArgumentException(
                    "sourceOwnedChunks must be between 0 and chunk boundary count");
        }
    }

    public boolean isSourceOwned(int chunkIndex) {
        return chunkIndex >= chunkBoundaries.size() - sourceOwnedChunks;
    }
}
