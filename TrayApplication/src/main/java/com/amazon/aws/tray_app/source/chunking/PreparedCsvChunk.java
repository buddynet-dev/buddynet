package com.amazon.aws.tray_app.source.chunking;

import java.nio.file.Path;
import java.util.Objects;

/**
 * A materialized CSV task input containing the shared header and one payload range.
 */
public record PreparedCsvChunk(
        ChunkBoundary boundary,
        Path chunkFile
) {
    public PreparedCsvChunk {
        Objects.requireNonNull(boundary, "boundary");
        Objects.requireNonNull(chunkFile, "chunkFile");
    }
}
