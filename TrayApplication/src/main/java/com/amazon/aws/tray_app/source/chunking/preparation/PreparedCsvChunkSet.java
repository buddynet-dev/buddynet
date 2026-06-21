package com.amazon.aws.tray_app.source.chunking.preparation;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Prepared task inputs for one selected CSV.
 */
public record PreparedCsvChunkSet(
        UUID fileId,
        UUID generationId,
        Path sourceFile,
        long sourceSizeBytes,
        long sourceLastModifiedMillis,
        ChunkBoundary headerBoundary,
        List<PreparedCsvChunk> chunks
) {
    public PreparedCsvChunkSet {
        Objects.requireNonNull(fileId, "fileId");
        Objects.requireNonNull(generationId, "generationId");
        Objects.requireNonNull(sourceFile, "sourceFile");
        Objects.requireNonNull(headerBoundary, "headerBoundary");
        Objects.requireNonNull(chunks, "chunks");
        chunks = List.copyOf(chunks);
        for (int index = 0; index < chunks.size(); index++) {
            PreparedCsvChunk chunk = chunks.get(index);
            if (!fileId.equals(chunk.id().fileId())
                    || !generationId.equals(chunk.id().generationId())
                    || chunk.id().chunkIndex() != index) {
                throw new IllegalArgumentException(
                        "Prepared chunks must match the set generation and index order");
            }
        }
    }
}
