package com.amazon.aws.tray_app.worker.staging.model;

import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkId;

import java.util.Objects;
import java.util.UUID;

/**
 * Worker-cache identity scoped by the source node that owns the chunk.
 */
public record StagedChunkKey(
        UUID sourceNodeId,
        StagingChunkId chunkId
) {
    public StagedChunkKey {
        Objects.requireNonNull(sourceNodeId, "sourceNodeId");
        Objects.requireNonNull(chunkId, "chunkId");
    }
}
