package com.amazon.aws.tray_app.worker.staging.cache;

import com.amazon.aws.tray_app.source.chunking.staging.StagingBundleId;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunkKey;

import java.util.UUID;

record BundleKey(UUID sourceNodeId, UUID fileId, UUID generationId) {

    static BundleKey from(StagedChunkKey key) {
        return new BundleKey(
                key.sourceNodeId(),
                key.chunkId().fileId(),
                key.chunkId().generationId());
    }

    StagingBundleId stagingBundleId() {
        return new StagingBundleId(fileId, generationId);
    }
}
