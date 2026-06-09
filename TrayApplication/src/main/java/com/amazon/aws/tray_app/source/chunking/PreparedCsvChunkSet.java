package com.amazon.aws.tray_app.source.chunking;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Prepared task inputs for one selected CSV and chunk size.
 */
public record PreparedCsvChunkSet(
        Path sourceFile,
        long chunkSizeBytes,
        ChunkBoundary headerBoundary,
        List<PreparedCsvChunk> chunks
) {
    public PreparedCsvChunkSet {
        Objects.requireNonNull(sourceFile, "sourceFile");
        Objects.requireNonNull(headerBoundary, "headerBoundary");
        Objects.requireNonNull(chunks, "chunks");
        chunks = List.copyOf(chunks);
    }
}
