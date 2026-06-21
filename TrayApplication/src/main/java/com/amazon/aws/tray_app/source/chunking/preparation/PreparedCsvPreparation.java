package com.amazon.aws.tray_app.source.chunking.preparation;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.chunking.boundary.ChunkingResult;
import com.amazon.aws.tray_app.source.file.local.RegisteredLocalFile;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkId;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Thread-safe mutable state for one selected file's prechunk generation.
 */
final class PreparedCsvPreparation {

    private final UUID fileId;
    private final UUID generationId;
    private final Path sourceFile;
    private final long sourceSizeBytes;
    private final long sourceLastModifiedMillis;
    private final CompletableFuture<PreparedCsvChunkPlan> plan = new CompletableFuture<>();
    private final CompletableFuture<PreparedCsvChunkSet> result = new CompletableFuture<>();

    private boolean cancellationRequested;
    private PreparedCsvPreparationStatus status = PreparedCsvPreparationStatus.PLANNING;
    private ChunkBoundary headerBoundary;
    private int sourceOwnedChunks;
    private PreparedCsvChunk[] chunks = new PreparedCsvChunk[0];
    private String failureMessage;

    PreparedCsvPreparation(RegisteredLocalFile file) {
        fileId = file.fileId();
        generationId = UUID.randomUUID();
        sourceFile = file.path();
        sourceSizeBytes = file.sizeBytes();
        sourceLastModifiedMillis = file.lastModifiedMillis();
    }

    UUID generationId() {
        return generationId;
    }

    CompletableFuture<PreparedCsvChunkSet> result() {
        return result;
    }

    CompletableFuture<PreparedCsvChunkPlan> plan() {
        return plan;
    }

    boolean sourceFileUnchanged() {
        try {
            return Files.size(sourceFile) == sourceSizeBytes
                    && Files.getLastModifiedTime(sourceFile).toMillis()
                    == sourceLastModifiedMillis;
        } catch (IOException e) {
            return false;
        }
    }

    synchronized void initialize(ChunkingResult boundaries, int sourceOwnedChunks) {
        headerBoundary = boundaries.headerBoundary();
        if (sourceOwnedChunks < 0 || sourceOwnedChunks > boundaries.chunks().size()) {
            throw new IllegalArgumentException(
                    "sourceOwnedChunks must be between 0 and chunk count");
        }
        this.sourceOwnedChunks = sourceOwnedChunks;
        chunks = new PreparedCsvChunk[boundaries.chunks().size()];
        status = PreparedCsvPreparationStatus.PREPARING;
        plan.complete(new PreparedCsvChunkPlan(
                fileId,
                generationId,
                boundaries.headerBoundary(),
                boundaries.chunks(),
                sourceOwnedChunks));
    }

    synchronized boolean publish(int index, PreparedCsvChunk chunk) {
        if (cancellationRequested) {
            return false;
        }
        chunks[index] = chunk;
        return true;
    }

    synchronized void markCompleted() {
        status = PreparedCsvPreparationStatus.COMPLETED;
    }

    synchronized void markFailed(String message) {
        status = PreparedCsvPreparationStatus.FAILED;
        failureMessage = message;
        plan.completeExceptionally(new IllegalStateException(message));
    }

    synchronized List<PreparedCsvChunk> readyChunks() {
        List<PreparedCsvChunk> ready = new ArrayList<>();
        for (PreparedCsvChunk chunk : chunks) {
            if (chunk != null) {
                ready.add(chunk);
            }
        }
        return List.copyOf(ready);
    }

    synchronized Optional<PreparedCsvChunk> readyChunk(StagingChunkId chunkId) {
        if (!fileId.equals(chunkId.fileId())
                || !generationId.equals(chunkId.generationId())
                || chunkId.chunkIndex() >= chunks.length) {
            return Optional.empty();
        }
        return Optional.ofNullable(chunks[chunkId.chunkIndex()]);
    }

    synchronized PreparedCsvChunkManifest snapshot() {
        return new PreparedCsvChunkManifest(
                fileId,
                generationId,
                sourceFile,
                sourceSizeBytes,
                sourceLastModifiedMillis,
                status,
                Optional.ofNullable(headerBoundary),
                chunks.length,
                sourceOwnedChunks,
                readyChunks(),
                Optional.ofNullable(failureMessage));
    }

    synchronized void cancel() {
        cancellationRequested = true;
        plan.cancel(false);
    }

    synchronized boolean isCancelled() {
        return cancellationRequested;
    }
}
