package com.amazon.aws.tray_app.source.chunking.preparation;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Immutable progress snapshot for one selected file's prechunk generation.
 */
public record PreparedCsvChunkManifest(
        UUID fileId,
        UUID generationId,
        Path sourceFile,
        long sourceSizeBytes,
        long sourceLastModifiedMillis,
        PreparedCsvPreparationStatus status,
        Optional<ChunkBoundary> headerBoundary,
        int totalChunks,
        int sourceOwnedChunks,
        List<PreparedCsvChunk> readyChunks,
        Optional<String> failureMessage
) {
    public PreparedCsvChunkManifest {
        Objects.requireNonNull(fileId, "fileId");
        Objects.requireNonNull(generationId, "generationId");
        Objects.requireNonNull(sourceFile, "sourceFile");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(headerBoundary, "headerBoundary");
        Objects.requireNonNull(readyChunks, "readyChunks");
        Objects.requireNonNull(failureMessage, "failureMessage");
        if (sourceSizeBytes < 0
                || totalChunks < 0
                || sourceOwnedChunks < 0
                || sourceOwnedChunks > totalChunks
                || readyChunks.size() > totalChunks) {
            throw new IllegalArgumentException("Invalid prechunk manifest sizes");
        }
        readyChunks = List.copyOf(readyChunks);
        for (PreparedCsvChunk chunk : readyChunks) {
            if (!fileId.equals(chunk.id().fileId())
                    || !generationId.equals(chunk.id().generationId())) {
                throw new IllegalArgumentException(
                        "Ready chunk belongs to a different file generation");
            }
        }
    }

    public boolean isSourceOwned(PreparedCsvChunk chunk) {
        return chunk.id().chunkIndex() >= totalChunks - sourceOwnedChunks;
    }

    public boolean isRemoteEligible(PreparedCsvChunk chunk) {
        return !isSourceOwned(chunk);
    }
}
