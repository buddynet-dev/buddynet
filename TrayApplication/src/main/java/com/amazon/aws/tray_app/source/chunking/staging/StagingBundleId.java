package com.amazon.aws.tray_app.source.chunking.staging;

import java.util.Objects;
import java.util.UUID;

/**
 * Stable identity of one staged file generation, independent of chunk storage.
 */
public record StagingBundleId(UUID fileId, UUID generationId) {

    public StagingBundleId {
        Objects.requireNonNull(fileId, "fileId");
        Objects.requireNonNull(generationId, "generationId");
    }

    public static StagingBundleId from(StagingChunkId chunkId) {
        Objects.requireNonNull(chunkId, "chunkId");
        return new StagingBundleId(chunkId.fileId(), chunkId.generationId());
    }
}
