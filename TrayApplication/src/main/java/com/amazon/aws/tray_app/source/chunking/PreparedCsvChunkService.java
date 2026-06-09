package com.amazon.aws.tray_app.source.chunking;

import com.amazon.aws.tray_app.config.BenchmarkProperties;
import com.amazon.aws.tray_app.source.file.local.RegisteredLocalFile;
import com.amazon.aws.tray_app.source.job.JobCompletedEvent;
import com.amazon.aws.tray_app.source.job.JobFailedEvent;
import com.amazon.aws.tray_app.utils.io.CsvChunkStreamWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Materializes CSV task files after file selection so job execution can reuse
 * them without copying the same source ranges on the critical path.
 */
@Service
public class PreparedCsvChunkService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(PreparedCsvChunkService.class);
    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private final CsvChunkerService csvChunkerService;
    private final CsvChunkStreamWriter csvChunkStreamWriter;
    private final PrechunkProperties properties;
    private final BenchmarkProperties benchmarkProperties;
    private final ExecutorService preparationExecutor;
    private final ExecutorService copyExecutor;
    private final Map<UUID, Preparation> preparations = new ConcurrentHashMap<>();
    private volatile boolean shuttingDown;

    public PreparedCsvChunkService(CsvChunkerService csvChunkerService,
                                   CsvChunkStreamWriter csvChunkStreamWriter,
                                   PrechunkProperties properties,
                                   BenchmarkProperties benchmarkProperties) {
        this.csvChunkerService = csvChunkerService;
        this.csvChunkStreamWriter = csvChunkStreamWriter;
        this.properties = properties;
        this.benchmarkProperties = benchmarkProperties;
        this.preparationExecutor = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("csv-prechunk").daemon().factory());
        this.copyExecutor = Executors.newFixedThreadPool(
                properties.getCopyWorkers(),
                Thread.ofPlatform().name("csv-prechunk-copy-", 1).daemon().factory());
    }

    public void prepareAsync(RegisteredLocalFile file, long chunkSizeBytes) {
        if (!properties.isEnabled()) {
            return;
        }
        if (chunkSizeBytes <= 0) {
            throw new IllegalArgumentException("chunkSizeBytes must be positive");
        }

        Preparation preparation = new Preparation();
        if (preparations.putIfAbsent(file.fileId(), preparation) != null) {
            return;
        }

        log.info("[prechunk] scheduling {} with chunkSize={}MB copyWorkers={}",
                file.fileName(), mebibytes(chunkSizeBytes), properties.getCopyWorkers());
        try {
            preparationExecutor.execute(
                    () -> completePreparation(file, chunkSizeBytes, preparation));
        } catch (RejectedExecutionException e) {
            preparations.remove(file.fileId(), preparation);
            preparation.result.completeExceptionally(e);
            throw e;
        }
    }

    public Optional<PreparedCsvChunkSet> completed(UUID fileId, long chunkSizeBytes) {
        Preparation preparation = preparations.get(fileId);
        PreparedCsvChunkSet set = preparation == null
                ? null
                : completedSet(preparation.result);
        if (set == null || set.chunkSizeBytes() != chunkSizeBytes) {
            return Optional.empty();
        }
        return Optional.of(set);
    }

    /**
     * Discards prepared data when the selected file is removed or a job starts
     * before preparation has completed.
     */
    public void discard(UUID fileId) {
        Preparation preparation = preparations.remove(fileId);
        if (preparation == null) {
            return;
        }

        preparation.cancel();
        PreparedCsvChunkSet set = completedSet(preparation.result);
        if (set != null) {
            deletePreparedFiles(set);
        }
    }

    @EventListener
    public void onJobCompleted(JobCompletedEvent event) {
        discardAll("job " + shortId(event.jobId()) + " completed");
    }

    @EventListener
    public void onJobFailed(JobFailedEvent event) {
        discardAll("job " + shortId(event.jobId()) + " failed");
    }

    private void completePreparation(RegisteredLocalFile file,
                                     long chunkSizeBytes,
                                     Preparation preparation) {
        try {
            PreparedCsvChunkSet set = prepare(file, chunkSizeBytes, preparation);
            preparation.result.complete(set);
            if (isCancellationRequested(preparation)
                    || preparations.get(file.fileId()) != preparation) {
                deletePreparedFiles(set);
            }
        } catch (CancellationException e) {
            preparation.result.cancel(false);
            preparations.remove(file.fileId(), preparation);
            log.info("[prechunk] cancelled preparation for {} because it is no longer needed",
                    file.fileName());
        } catch (RuntimeException e) {
            preparation.result.completeExceptionally(e);
            preparations.remove(file.fileId(), preparation);
            log.warn("[prechunk] failed for {}: {}", file.fileName(), e.getMessage());
        }
    }

    private PreparedCsvChunkSet prepare(RegisteredLocalFile file,
                                        long chunkSizeBytes,
                                        Preparation preparation) {
        long started = System.nanoTime();
        long boundaryStarted = System.nanoTime();
        ChunkingResult boundaries =
                csvChunkerService.computeBoundaries(file.path(), chunkSizeBytes);
        long boundaryNanos = System.nanoTime() - boundaryStarted;

        long materializeStarted = System.nanoTime();
        PreparedCsvChunk[] copiedChunks = new PreparedCsvChunk[boundaries.chunks().size()];
        int workerCount = Math.min(properties.getCopyWorkers(), boundaries.chunks().size());
        List<Future<?>> copyTasks = new ArrayList<>(workerCount);

        try {
            for (int workerIndex = 0; workerIndex < workerCount; workerIndex++) {
                int firstChunkIndex = workerIndex;
                copyTasks.add(copyExecutor.submit(() -> copyChunks(
                        file,
                        boundaries,
                        firstChunkIndex,
                        workerCount,
                        copiedChunks,
                        preparation)));
            }
            for (Future<?> copyTask : copyTasks) {
                copyTask.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            cancelCopies(copyTasks, preparation);
            deleteCopiedChunks(copiedChunks);
            throw new CancellationException("Prechunking was interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            boolean cancelled = isCancellationRequested(preparation)
                    || cause instanceof CancellationException
                    || causedByInterruptedCopy(cause);
            cancelCopies(copyTasks, preparation);
            deleteCopiedChunks(copiedChunks);
            if (cancelled) {
                throw new CancellationException("Prechunking is no longer needed");
            }
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException("Failed to prepare CSV chunks", cause);
        }

        List<PreparedCsvChunk> chunks = Arrays.asList(copiedChunks);
        long materializeNanos = System.nanoTime() - materializeStarted;
        long totalNanos = System.nanoTime() - started;
        long copiedBytes = copiedBytes(boundaries);
        PreparedCsvChunkSet set = new PreparedCsvChunkSet(
                file.path(),
                chunkSizeBytes,
                boundaries.headerBoundary(),
                chunks);

        log.info("[prechunk] prepared {} chunk file(s) for {} in {}ms",
                chunks.size(), file.fileName(), toMillis(totalNanos));
        if (benchmarkProperties.isEnabled()) {
            log.info("[benchmark] prechunk file={} ({}MB) | chunks={} | chunkSize={}MB | copyWorkers={} | boundary={}ms | tempFileCreate={}ms | total={}ms | tempBytes={}MB | throughput={}MB/s",
                    file.fileName(),
                    mebibytes(file.sizeBytes()),
                    chunks.size(),
                    mebibytes(chunkSizeBytes),
                    properties.getCopyWorkers(),
                    toMillis(boundaryNanos),
                    toMillis(materializeNanos),
                    toMillis(totalNanos),
                    mebibytes(copiedBytes),
                    throughputMebibytes(copiedBytes, materializeNanos));
        }

        return set;
    }

    private void copyChunks(RegisteredLocalFile file,
                            ChunkingResult boundaries,
                            int firstChunkIndex,
                            int workerCount,
                            PreparedCsvChunk[] copiedChunks,
                            Preparation preparation) {
        boolean completed = false;
        try {
            for (int index = firstChunkIndex;
                 index < boundaries.chunks().size();
                 index += workerCount) {
                abortIfRequested(preparation);
                PreparedCsvChunk chunk = copyChunk(
                        file,
                        boundaries.headerBoundary(),
                        boundaries.chunks().get(index),
                        preparation);
                copiedChunks[index] = chunk;
                abortIfRequested(preparation);
            }
            completed = true;
        } finally {
            if (!completed) {
                deleteWorkerChunks(firstChunkIndex, workerCount, copiedChunks);
            }
        }
    }

    private PreparedCsvChunk copyChunk(RegisteredLocalFile file,
                                       ChunkBoundary headerBoundary,
                                       ChunkBoundary chunkBoundary,
                                       Preparation preparation) {
        Path chunkFile = null;
        try {
            chunkFile = Files.createTempFile("tray-prechunk-", ".csv");
            try (FileChannel output =
                         FileChannel.open(chunkFile, StandardOpenOption.WRITE)) {
                csvChunkStreamWriter.writeCancellable(
                        file.path(),
                        headerBoundary,
                        chunkBoundary,
                        output,
                        () -> isCancellationRequested(preparation));
            }
            return new PreparedCsvChunk(chunkBoundary, chunkFile);
        } catch (IOException e) {
            deleteFile(chunkFile);
            throw new UncheckedIOException("Failed to prepare CSV chunk", e);
        } catch (RuntimeException e) {
            deleteFile(chunkFile);
            throw e;
        }
    }

    private void abortIfRequested(Preparation preparation) {
        if (isCancellationRequested(preparation)) {
            throw new CancellationException("Prechunking is no longer needed");
        }
    }

    private boolean isCancellationRequested(Preparation preparation) {
        return preparation.isCancelled()
                || shuttingDown
                || Thread.currentThread().isInterrupted();
    }

    private void cancelCopies(List<Future<?>> copyTasks,
                              Preparation preparation) {
        preparation.cancel();
        copyTasks.forEach(task -> task.cancel(true));
    }

    private void deleteWorkerChunks(int firstChunkIndex,
                                    int workerCount,
                                    PreparedCsvChunk[] copiedChunks) {
        for (int index = firstChunkIndex;
             index < copiedChunks.length;
             index += workerCount) {
            PreparedCsvChunk chunk = copiedChunks[index];
            if (chunk != null) {
                deleteFile(chunk.chunkFile());
                copiedChunks[index] = null;
            }
        }
    }

    private void deleteCopiedChunks(PreparedCsvChunk[] copiedChunks) {
        for (PreparedCsvChunk chunk : copiedChunks) {
            if (chunk != null) {
                deleteFile(chunk.chunkFile());
            }
        }
    }

    private long copiedBytes(ChunkingResult boundaries) {
        long headerBytes = boundaries.headerBoundary().endByte()
                - boundaries.headerBoundary().startByte();
        long payloadBytes = boundaries.chunks().stream()
                .mapToLong(boundary -> boundary.endByte() - boundary.startByte())
                .sum();
        return payloadBytes + headerBytes * boundaries.chunks().size();
    }

    private void discardAll(String reason) {
        List<Map.Entry<UUID, Preparation>> entries =
                new ArrayList<>(preparations.entrySet());
        int deletedSets = 0;

        for (Map.Entry<UUID, Preparation> entry : entries) {
            Preparation preparation = entry.getValue();
            if (!preparations.remove(entry.getKey(), preparation)) {
                continue;
            }

            preparation.cancel();
            PreparedCsvChunkSet set = completedSet(preparation.result);
            if (set != null) {
                deletePreparedFiles(set);
                deletedSets++;
            }
        }

        if (!entries.isEmpty()) {
            log.info("[prechunk] cleared {} completed chunk set(s) after {}",
                    deletedSets, reason);
        }
    }

    private void deletePreparedFiles(PreparedCsvChunkSet set) {
        int deleted = 0;
        for (PreparedCsvChunk chunk : set.chunks()) {
            if (deleteFile(chunk.chunkFile())) {
                deleted++;
            }
        }
        if (deleted > 0) {
            log.info("[prechunk] deleted {} prepared chunk file(s) for {}",
                    deleted, set.sourceFile().getFileName());
        }
    }

    private boolean deleteFile(Path file) {
        if (file == null) {
            return false;
        }
        try {
            return Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("[prechunk] failed to delete {}: {}", file, e.getMessage());
            return false;
        }
    }

    private PreparedCsvChunkSet completedSet(
            CompletableFuture<PreparedCsvChunkSet> future) {
        if (!future.isDone()
                || future.isCompletedExceptionally()
                || future.isCancelled()) {
            return null;
        }
        return future.getNow(null);
    }

    private boolean causedByInterruptedCopy(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof InterruptedIOException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private long toMillis(long nanos) {
        return nanos / 1_000_000;
    }

    private long mebibytes(long bytes) {
        return bytes / 1024 / 1024;
    }

    private long throughputMebibytes(long bytes, long nanos) {
        if (nanos <= 0) {
            return 0;
        }
        return bytes * NANOS_PER_SECOND / nanos / 1024 / 1024;
    }

    private String shortId(UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
    }

    @Override
    public void destroy() throws InterruptedException {
        shuttingDown = true;
        discardAll("shutdown");
        preparationExecutor.shutdownNow();
        copyExecutor.shutdownNow();
        preparationExecutor.awaitTermination(5, TimeUnit.SECONDS);
        copyExecutor.awaitTermination(5, TimeUnit.SECONDS);
    }

    private static final class Preparation {
        private final CompletableFuture<PreparedCsvChunkSet> result = new CompletableFuture<>();
        private final AtomicBoolean cancellationRequested = new AtomicBoolean();

        private void cancel() {
            cancellationRequested.set(true);
        }

        private boolean isCancelled() {
            return cancellationRequested.get();
        }
    }
}
