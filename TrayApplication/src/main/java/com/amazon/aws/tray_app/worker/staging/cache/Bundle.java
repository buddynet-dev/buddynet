package com.amazon.aws.tray_app.worker.staging.cache;

import com.amazon.aws.tray_app.worker.staging.model.StagedChunkKey;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

final class Bundle {

    private final Path bundleFile;
    private final long headerSizeBytes;
    private final List<StagedChunkKey> chunkKeys = new ArrayList<>();
    private long sizeBytes;

    Bundle(Path bundleFile, long headerSizeBytes, long sizeBytes) {
        this.bundleFile = bundleFile;
        this.headerSizeBytes = headerSizeBytes;
        this.sizeBytes = sizeBytes;
    }

    Path bundleFile() {
        return bundleFile;
    }

    long headerSizeBytes() {
        return headerSizeBytes;
    }

    List<StagedChunkKey> chunkKeys() {
        return chunkKeys;
    }

    long sizeBytes() {
        return sizeBytes;
    }

    void setSizeBytes(long sizeBytes) {
        this.sizeBytes = sizeBytes;
    }
}
