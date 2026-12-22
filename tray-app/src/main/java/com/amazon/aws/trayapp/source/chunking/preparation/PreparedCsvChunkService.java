package com.amazon.aws.trayapp.source.chunking.preparation;

import com.amazon.aws.trayapp.config.BenchmarkProperties;
import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;
import com.amazon.aws.trayapp.source.chunking.boundary.ChunkingResult;
import com.amazon.aws.trayapp.source.chunking.boundary.CsvChunkerService;
import com.amazon.aws.trayapp.source.file.local.RegisteredLocalFile;
import com.amazon.aws.trayapp.source.job.JobCompletedEvent;
import com.amazon.aws.trayapp.source.job.JobFailedEvent;
import com.amazon.aws.trayapp.source.chunking.staging.StagingChunkId;
import com.amazon.aws.trayapp.utils.io.CsvChunkStreamWriter;
import com.amazon.aws.trayapp.config.SourceProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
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

/**
 * Materializes CSV task files after file selection so job execution can reuse
 * them without copying the same source ranges on the critical path.
 *
 * <p>A completed preparation remains worker-visible while workers stage data
 * and while its job runs. Job completion or failure ends that staging
 * lifecycle and deletes the prepared files.</p>
 */
@Service
public class PreparedCsvChunkService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(PreparedCsvChunkService.class);
    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private final CsvChunkerService csvChunkerService;
    private final CsvChunkStreamWriter csvChunkStreamWriter;
    private final PrechunkProperties properties;
    private final BenchmarkProperties benchmarkProperties;
    private final long chunkSizeBytes;
    private final boolean distribute;
    private final ExecutorService preparationExecutor;
    private final ExecutorService copyExecutor;
    private final Map<UUID, PreparedCsvPreparation> preparations = new ConcurrentHashMap<>();
    private volatile boolean shuttingDown;

    @Autowired
    public PreparedCsvChunkService(CsvChunkerService csvChunkerService,
                                   CsvChunkStreamWriter csvChunkStreamWriter,
                                   PrechunkProperties properties,
                                   BenchmarkProperties benchmarkProperties,
                                   SourceProperties sourceProperties) {
        this(csvChunkerService, csvChunkStreamWriter, properties, benchmarkProperties,
                sourceProperties.getChunkSize(), sourceProperties.isDistribute());
    }

    PreparedCsvChunkService(CsvChunkerService csvChunkerService,
                            CsvChunkStreamWriter csvChunkStreamWriter,
                            PrechunkProperties properties,
                            BenchmarkProperties benchmarkProperties,
                            DataSize chunkSize,
                            boolean distribute) {
        this.csvChunkerService = csvChunkerService;
        this.csvChunkStreamWriter = csvChunkStreamWriter;
        this.properties = properties;
        this.benchmarkProperties = benchmarkProperties;
        this.chunkSizeBytes = chunkSize.toBytes();
        this.distribute = distribute;
        this.preparationExecutor = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("csv-prechunk").daemon().factory());
        this.copyExecutor = Executors.newFixedThreadPool(
                properties.getCopyWorkers(),
                Thread.ofPlatform().name("csv-prechunk-copy-", 1).daemon().factory());
    }

    public void prepareAsync(RegisteredLocalFile file) {
        if (!distribute || !properties.isEnabled()) {
            return;
        }

        PreparedCsvPreparation preparation = new PreparedCsvPreparation(file);
        if (preparations.putIfAbsent(file.fileId(), preparation) != null) {
            return;
        }

        log.info("[prechunk] scheduling {} with remoteChunkSize={}MB localShare={} copyWorkers={}",
                file.fileName(),
                mebibytes(chunkSizeBytes),
                properties.getLocalShare(),
                properties.getCopyWorkers());
        try {
            preparationExecutor.execute(
                    () -> completePreparation(file, preparation));
        } catch (RejectedExecutionException e) {
            preparations.remove(file.fileId(), preparation);
            preparation.result().completeExceptionally(e);
            throw e;
        }
    }

    /**
     * Returns the current generation snapshot, including chunks that are ready
     * before the complete set has finished.
     */
    public Optional<PreparedCsvChunkManifest> manifest(UUID fileId) {
        PreparedCsvPreparation preparation = preparations.get(fileId);
        return preparation == null
                ? Optional.empty()
                : Optional.of(preparation.snapshot());
    }

    /**
     * Returns immutable snapshots for the internal staging API.
     */
    public List<PreparedCsvChunkManifest> manifests() {
        return preparations.values().stream()
                .map(PreparedCsvPreparation::snapshot)
                .sorted(Comparator.comparing(PreparedCsvChunkManifest::fileId))
                .toList();
    }

    /**
     * Resolves only an atomically published chunk from the requested generation.
     */
    public Optional<PreparedCsvChunk> readyChunk(StagingChunkId chunkId) {
        PreparedCsvPreparation preparation = preparations.get(chunkId.fileId());
        return preparation == null
                ? Optional.empty()
                : preparation.readyChunk(chunkId);
    }

    public Optional<PreparedCsvChunkSet> completed(UUID fileId) {
        PreparedCsvPreparation preparation = preparations.get(fileId);
        PreparedCsvChunkSet set = preparation == null
                ? null
                : completedSet(preparation.result());
        return Optional.ofNullable(set);
    }

    /**
     * Returns the generation and boundaries established by prechunk planning.
     *
     * <p>If copying is still running, job creation waits only for boundary
     * planning, not for materialization of every chunk file.</p>
     */
    public Optional<PreparedCsvChunkPlan> plan(UUID fileId) {
        PreparedCsvPreparation preparation = preparations.get(fileId);
        if (preparation == null) {
            return Optional.empty();
        }
        if (!preparation.sourceFileUnchanged()) {
            discard(fileId);
            throw new IllegalStateException(
                    "Selected CSV changed after it was registered; select the file again");
        }
        try {
            return Optional.of(preparation.plan().get());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (ExecutionException | CancellationException e) {
            return Optional.empty();
        }
    }

    public boolean hasWorkerVisibleWork() {
        return preparations.values().stream()
                .map(PreparedCsvPreparation::snapshot)
                .anyMatch(manifest -> manifest.readyChunks().stream()
                        .anyMatch(manifest::isRemoteEligible));
    }

    /**
     * Discards prepared data when the selected file is replaced or no longer
     * needs its current preparation generation.
     */
    public void discard(UUID fileId) {
        PreparedCsvPreparation preparation = preparations.remove(fileId);
        if (preparation == null) {
            return;
        }

        preparation.cancel();
        PreparedCsvChunkSet set = completedSet(preparation.result());
        deletePreparedFiles(set == null
                ? preparation.readyChunks()
                : set.chunks());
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
                                     PreparedCsvPreparation preparation) {
        try {
            PreparedCsvChunkSet set = prepare(file, preparation);
            preparation.markCompleted();
            preparation.result().complete(set);
            if (isCancellationRequested(preparation)
                    || preparations.get(file.fileId()) != preparation) {
                deletePreparedFiles(set.chunks());
            }
        } catch (CancellationException e) {
            preparation.result().cancel(false);
            preparations.remove(file.fileId(), preparation);
            log.info("[prechunk] cancelled preparation for {} because it is no longer needed",
                    file.fileName());
        } catch (RuntimeException e) {
            preparation.markFailed(e.getMessage());
            preparation.result().completeExceptionally(e);
            log.warn("[prechunk] failed for {}: {}", file.fileName(), e.getMessage());
        }
    }

    private PreparedCsvChunkSet prepare(RegisteredLocalFile file,
                                        PreparedCsvPreparation preparation) {
        long started = System.nanoTime();
        long boundaryStarted = System.nanoTime();
        ChunkingResult uniformBoundaries =
                csvChunkerService.computeBoundaries(file.path(), chunkSizeBytes);
        ChunkingResult boundaries = partitionForSource(uniformBoundaries);
        long boundaryNanos = System.nanoTime() - boundaryStarted;
        int sourceOwnedChunks = properties.getLocalShare() > 0.0
                && !boundaries.chunks().isEmpty()
                ? 1
                : 0;
        preparation.initialize(boundaries, sourceOwnedChunks);

        long materializeStarted = System.nanoTime();
        int workerCount = Math.min(properties.getCopyWorkers(), boundaries.chunks().size());
        List<Future<?>> copyTasks = new ArrayList<>(workerCount);

        try {
            for (int workerIndex = 0; workerIndex < workerCount; workerIndex++) {
                int firstChunkIndex = workerIndex * boundaries.chunks().size() / workerCount;
                int endChunkIndex = (workerIndex + 1) * boundaries.chunks().size() / workerCount;
                copyTasks.add(copyExecutor.submit(() -> copyChunks(
                        file,
                        boundaries,
                        firstChunkIndex,
                        endChunkIndex,
                        preparation)));
            }
            for (Future<?> copyTask : copyTasks) {
                copyTask.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            preparation.cancel();
            cancelCopyTasks(copyTasks);
            deletePreparedFiles(preparation.readyChunks());
            throw new CancellationException("Prechunking was interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            boolean cancelled = isCancellationRequested(preparation)
                    || cause instanceof CancellationException
                    || causedByInterruptedCopy(cause);
            cancelCopyTasks(copyTasks);
            if (cancelled) {
                preparation.cancel();
                deletePreparedFiles(preparation.readyChunks());
                throw new CancellationException("Prechunking is no longer needed");
            }
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException("Failed to prepare CSV chunks", cause);
        }

        List<PreparedCsvChunk> chunks = preparation.readyChunks();
        if (chunks.size() != boundaries.chunks().size()) {
            deletePreparedFiles(chunks);
            throw new IllegalStateException("Prechunking completed without publishing every chunk");
        }
        long materializeNanos = System.nanoTime() - materializeStarted;
        long totalNanos = System.nanoTime() - started;
        long copiedBytes = copiedBytes(boundaries);
        long sourceOwnedBytes = sourceOwnedBytes(boundaries, sourceOwnedChunks);
        long remoteEligibleBytes = payloadBytes(boundaries) - sourceOwnedBytes;
        PreparedCsvChunkSet set = new PreparedCsvChunkSet(
                file.fileId(),
                preparation.generationId(),
                file.path(),
                file.sizeBytes(),
                file.lastModifiedMillis(),
                boundaries.headerBoundary(),
                chunks);

        log.info("[prechunk] prepared {} chunk file(s) for {} in {}ms localOwned={} ({}MB) remoteEligible={} ({}MB)",
                chunks.size(),
                file.fileName(),
                toMillis(totalNanos),
                sourceOwnedChunks,
                mebibytes(sourceOwnedBytes),
                chunks.size() - sourceOwnedChunks,
                mebibytes(remoteEligibleBytes));
        if (benchmarkProperties.isEnabled()) {
            log.info("[benchmark] prechunk file={} ({}MB) | chunks={} | remoteChunkSize={}MB | localShare={} | localBytes={}MB | remoteBytes={}MB | copyWorkers={} | boundary={}ms | tempFileCreate={}ms | total={}ms | tempBytes={}MB | throughput={}MB/s",
                    file.fileName(),
                    mebibytes(file.sizeBytes()),
                    chunks.size(),
                    mebibytes(chunkSizeBytes),
                    properties.getLocalShare(),
                    mebibytes(sourceOwnedBytes),
                    mebibytes(remoteEligibleBytes),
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
                            int endChunkIndex,
                            PreparedCsvPreparation preparation) {
        for (int index = firstChunkIndex; index < endChunkIndex; index++) {
            abortIfRequested(preparation);
            PreparedCsvChunk chunk = copyChunk(
                    file,
                    boundaries.headerBoundary(),
                    boundaries.chunks().get(index),
                    preparation,
                    index);
            if (!preparation.publish(index, chunk)) {
                deleteFile(chunk.chunkFile());
                throw new CancellationException("Prechunking is no longer needed");
            }
            log.debug("[prechunk] published chunk {}/{} for {}",
                    index + 1, boundaries.chunks().size(), file.fileName());
        }
    }

    private PreparedCsvChunk copyChunk(RegisteredLocalFile file,
                                       ChunkBoundary headerBoundary,
                                       ChunkBoundary chunkBoundary,
                                       PreparedCsvPreparation preparation,
                                       int chunkIndex) {
        Path inProgressFile = null;
        Path publishedFile = null;
        try {
            String prefix = "tray-prechunk-"
                    + shortId(file.fileId()) + "-"
                    + shortId(preparation.generationId()) + "-"
                    + chunkIndex + "-";
            inProgressFile = Files.createTempFile(prefix, ".csv.part");
            try (FileChannel output =
                         FileChannel.open(inProgressFile, StandardOpenOption.WRITE)) {
                csvChunkStreamWriter.writeCancellable(
                        file.path(),
                        headerBoundary,
                        chunkBoundary,
                        output,
                        () -> isCancellationRequested(preparation));
            }
            abortIfRequested(preparation);
            String inProgressName = inProgressFile.getFileName().toString();
            publishedFile = inProgressFile.resolveSibling(
                    inProgressName.substring(0, inProgressName.length() - ".part".length()));
            Files.move(
                    inProgressFile,
                    publishedFile,
                    StandardCopyOption.ATOMIC_MOVE);
            return new PreparedCsvChunk(
                    new StagingChunkId(
                            file.fileId(),
                            preparation.generationId(),
                            chunkIndex),
                    chunkBoundary,
                    publishedFile,
                    Files.size(publishedFile));
        } catch (IOException e) {
            deleteFile(inProgressFile);
            deleteFile(publishedFile);
            throw new UncheckedIOException("Failed to prepare CSV chunk", e);
        } catch (RuntimeException e) {
            deleteFile(inProgressFile);
            deleteFile(publishedFile);
            throw e;
        }
    }

    private void abortIfRequested(PreparedCsvPreparation preparation) {
        if (isCancellationRequested(preparation)) {
            throw new CancellationException("Prechunking is no longer needed");
        }
    }

    private boolean isCancellationRequested(PreparedCsvPreparation preparation) {
        return preparation.isCancelled()
                || shuttingDown
                || Thread.currentThread().isInterrupted();
    }

    private void cancelCopyTasks(List<Future<?>> copyTasks) {
        copyTasks.forEach(task -> task.cancel(true));
    }

    private long copiedBytes(ChunkingResult boundaries) {
        long headerBytes = boundaries.headerBoundary().endByte()
                - boundaries.headerBoundary().startByte();
        return payloadBytes(boundaries) + headerBytes * boundaries.chunks().size();
    }

    private ChunkingResult partitionForSource(ChunkingResult uniformBoundaries) {
        List<ChunkBoundary> chunks = uniformBoundaries.chunks();
        double localShare = properties.getLocalShare();
        if (chunks.isEmpty() || localShare == 0.0) {
            return uniformBoundaries;
        }

        long dataStart = uniformBoundaries.headerBoundary().endByte();
        long dataEnd = chunks.getLast().endByte();
        long targetLocalBytes = Math.round((dataEnd - dataStart) * localShare);
        long targetSplit = dataEnd - targetLocalBytes;

        int splitIndex = 0;
        long closestDistance = Long.MAX_VALUE;
        for (int index = 0; index < chunks.size(); index++) {
            long distance = Math.abs(chunks.get(index).startByte() - targetSplit);
            if (distance < closestDistance) {
                splitIndex = index;
                closestDistance = distance;
            }
        }

        List<ChunkBoundary> partitioned = new ArrayList<>(
                chunks.subList(0, splitIndex));
        partitioned.add(new ChunkBoundary(
                chunks.get(splitIndex).startByte(),
                dataEnd));
        return new ChunkingResult(
                uniformBoundaries.headerBoundary(),
                partitioned);
    }

    private long payloadBytes(ChunkingResult boundaries) {
        return boundaries.chunks().stream()
                .mapToLong(boundary -> boundary.endByte() - boundary.startByte())
                .sum();
    }

    private long sourceOwnedBytes(ChunkingResult boundaries,
                                  int sourceOwnedChunks) {
        if (sourceOwnedChunks == 0) {
            return 0;
        }
        ChunkBoundary sourceBoundary = boundaries.chunks().getLast();
        return sourceBoundary.endByte() - sourceBoundary.startByte();
    }

    private void discardAll(String reason) {
        List<Map.Entry<UUID, PreparedCsvPreparation>> entries =
                new ArrayList<>(preparations.entrySet());
        int deletedSets = 0;

        for (Map.Entry<UUID, PreparedCsvPreparation> entry : entries) {
            PreparedCsvPreparation preparation = entry.getValue();
            if (!preparations.remove(entry.getKey(), preparation)) {
                continue;
            }

            preparation.cancel();
            PreparedCsvChunkSet set = completedSet(preparation.result());
            List<PreparedCsvChunk> chunks = set == null
                    ? preparation.readyChunks()
                    : set.chunks();
            if (!chunks.isEmpty()) {
                deletePreparedFiles(chunks);
                deletedSets++;
            }
        }

        if (!entries.isEmpty()) {
            log.info("[prechunk] cleared {} completed chunk set(s) after {}",
                    deletedSets, reason);
        }
    }

    private void deletePreparedFiles(List<PreparedCsvChunk> chunks) {
        int deleted = 0;
        for (PreparedCsvChunk chunk : chunks) {
            if (deleteFile(chunk.chunkFile())) {
                deleted++;
            }
        }
        if (deleted > 0) {
            log.info("[prechunk] deleted {} prepared chunk file(s)", deleted);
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

}
