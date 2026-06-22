package com.amazon.aws.tray_app.worker.staging.cache;

import com.amazon.aws.tray_app.source.chunking.staging.StagingBundleId;
import com.amazon.aws.tray_app.worker.staging.WorkerStagingProperties;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunk;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunkKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Bounded worker-side cache that appends staged chunks into one CSV bundle per
 * source file generation.
 *
 * <p>Every downloaded chunk retains its source identity and byte range inside
 * the bundle. Until execution is bundle-aware, a claimed cached task is
 * materialized as a short-lived header-plus-payload file.</p>
 */
@Component
public class StagedChunkCache implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(StagedChunkCache.class);
    private static final String FILE_PREFIX = "tray-staged-";
    private static final int COPY_BUFFER_BYTES = 1024 * 1024;

    private final Path cacheDirectory;
    private final long maxCacheBytes;
    private final boolean ownsCacheDirectory;
    private final Map<StagedChunkKey, CachedChunk> chunks = new HashMap<>();
    private final Map<BundleKey, Bundle> bundles =
            new LinkedHashMap<>(16, 0.75f, true);
    private final Map<UUID, List<StagingBundleId>> evictedBundlesBySource =
            new HashMap<>();
    private long cachedBytes;

    public StagedChunkCache(WorkerStagingProperties properties) {
        Path configuredDirectory = createCacheDirectory(properties);
        long configuredMaxCacheBytes = properties.getMaxCacheSize().toBytes();
        boolean ownsConfiguredDirectory = properties.getCacheDirectory().isBlank();
        if (configuredMaxCacheBytes <= 0) {
            throw new IllegalArgumentException("maxCacheBytes must be positive");
        }
        cacheDirectory = configuredDirectory.toAbsolutePath().normalize();
        maxCacheBytes = configuredMaxCacheBytes;
        ownsCacheDirectory = ownsConfiguredDirectory;
        try {
            Files.createDirectories(cacheDirectory);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to create staging cache directory", e);
        }
    }

    public synchronized Optional<StagedChunk> find(StagedChunkKey key) {
        CachedChunk cachedChunk = chunks.get(key);
        if (cachedChunk == null) {
            return Optional.empty();
        }
        BundleKey bundleKey = BundleKey.from(key);
        Bundle bundle = bundles.get(bundleKey);
        if (bundle == null || !isValid(cachedChunk, bundle)) {
            removeBundle(bundleKey, true);
            return Optional.empty();
        }
        return Optional.of(cachedChunk.chunk());
    }

    public boolean canStore(long sizeBytes) {
        return sizeBytes >= 0 && sizeBytes <= maxCacheBytes;
    }

    public synchronized boolean acceptsMoreStaging() {
        return cachedBytes < maxCacheBytes;
    }

    public long maxStagingChunkBytes() {
        return maxCacheBytes;
    }

    public Path createInProgressFile(StagedChunkKey key) {
        try {
            return Files.createTempFile(
                    cacheDirectory,
                    chunkFileStem(key) + "-",
                    ".csv.part");
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to create staging cache file", e);
        }
    }

    public synchronized StagedChunk publish(StagedChunkKey key,
                                            Path inProgressFile,
                                            long expectedSizeBytes) {
        Path normalizedPart = inProgressFile.toAbsolutePath().normalize();
        if (!cacheDirectory.equals(normalizedPart.getParent())) {
            throw new IllegalArgumentException(
                    "Staging file does not belong to the cache directory");
        }
        if (!canStore(expectedSizeBytes)) {
            throw new IllegalArgumentException(
                    "Staging chunk exceeds worker cache capacity");
        }

        try {
            long actualSizeBytes = Files.size(normalizedPart);
            if (actualSizeBytes != expectedSizeBytes) {
                throw new IllegalStateException(
                        "Staging chunk size mismatch: expected "
                                + expectedSizeBytes + " but received " + actualSizeBytes);
            }

            CachedChunk existingChunk = chunks.get(key);
            if (existingChunk != null && find(key).isPresent()) {
                deleteFile(normalizedPart);
                return existingChunk.chunk();
            }

            long headerSizeBytes = findHeaderSize(normalizedPart);
            BundleKey bundleKey = BundleKey.from(key);
            removeMatchingBundles(existingKey ->
                    existingKey.sourceNodeId().equals(bundleKey.sourceNodeId())
                            && existingKey.fileId().equals(bundleKey.fileId())
                            && !existingKey.generationId().equals(bundleKey.generationId()));

            Bundle bundle = bundles.get(bundleKey);
            long payloadSizeBytes = actualSizeBytes - headerSizeBytes;
            if (bundle != null && !headersMatch(bundle, normalizedPart, headerSizeBytes)) {
                throw new IllegalStateException(
                        "Staged chunk header does not match its generation bundle");
            }

            long additionalBytes = bundle == null
                    ? actualSizeBytes
                    : payloadSizeBytes;
            evictForCapacity(bundleKey, additionalBytes);
            bundle = bundles.get(bundleKey);
            if (bundle == null) {
                return createBundle(
                        bundleKey,
                        key,
                        normalizedPart,
                        actualSizeBytes,
                        headerSizeBytes,
                        payloadSizeBytes);
            }
            return appendToBundle(
                    bundle,
                    key,
                    normalizedPart,
                    actualSizeBytes,
                    payloadSizeBytes);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to publish staged chunk", e);
        }
    }

    /**
     * Builds a temporary one-chunk CSV for the current task execution contract.
     */
    public synchronized Path materialize(StagedChunkKey key) {
        find(key).orElseThrow(() ->
                new IllegalStateException("Staged chunk is no longer cached"));
        CachedChunk cachedChunk = chunks.get(key);
        StagedChunk chunk = cachedChunk.chunk();
        Path taskFile = null;
        try {
            taskFile = Files.createTempFile("tray-worker-staged-task-", ".csv");
            try (FileChannel source = FileChannel.open(
                    chunk.chunkFile(),
                    StandardOpenOption.READ);
                 FileChannel output = FileChannel.open(
                         taskFile,
                         StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.allocateDirect(COPY_BUFFER_BYTES);
                copyRange(source, output, 0, cachedChunk.headerSizeBytes(), buffer);
                copyRange(
                        source,
                        output,
                        cachedChunk.payloadOffsetBytes(),
                        cachedChunk.payloadOffsetBytes() + cachedChunk.payloadSizeBytes(),
                        buffer);
            }
            if (Files.size(taskFile) != chunk.sizeBytes()) {
                throw new IllegalStateException(
                        "Materialized staged chunk has an unexpected size");
            }
            return taskFile;
        } catch (IOException e) {
            deleteFile(taskFile);
            throw new UncheckedIOException("Failed to materialize staged chunk", e);
        } catch (RuntimeException e) {
            deleteFile(taskFile);
            throw e;
        }
    }

    public synchronized void invalidateGeneration(UUID sourceNodeId,
                                                  UUID fileId,
                                                  UUID generationId) {
        removeBundle(new BundleKey(sourceNodeId, fileId, generationId), true);
    }

    public synchronized void invalidateFile(UUID sourceNodeId, UUID fileId) {
        removeMatchingBundles(key -> key.sourceNodeId().equals(sourceNodeId)
                && key.fileId().equals(fileId));
    }

    public synchronized void invalidateSource(UUID sourceNodeId) {
        removeMatchingBundles(key -> key.sourceNodeId().equals(sourceNodeId));
        evictedBundlesBySource.remove(sourceNodeId);
    }

    public synchronized int size() {
        return chunks.size();
    }

    public synchronized long cachedBytes() {
        return cachedBytes;
    }

    public synchronized List<StagingBundleId> pollEvictedBundles(UUID sourceNodeId) {
        List<StagingBundleId> evicted =
                evictedBundlesBySource.remove(sourceNodeId);
        return evicted == null ? List.of() : evicted;
    }

    public void discardInProgress(Path file) {
        deleteFile(file);
    }

    private StagedChunk createBundle(BundleKey bundleKey,
                                     StagedChunkKey chunkKey,
                                     Path inProgressFile,
                                     long chunkSizeBytes,
                                     long headerSizeBytes,
                                     long payloadSizeBytes) throws IOException {
        Path bundleFile = cacheDirectory.resolve(bundleFileStem(bundleKey) + ".csv");
        Files.move(
                inProgressFile,
                bundleFile,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
        Bundle bundle = new Bundle(bundleFile, headerSizeBytes, chunkSizeBytes);
        StagedChunk chunk = new StagedChunk(chunkKey, bundleFile, chunkSizeBytes);
        bundle.chunkKeys().add(chunkKey);
        bundles.put(bundleKey, bundle);
        chunks.put(chunkKey, new CachedChunk(
                chunk,
                headerSizeBytes,
                headerSizeBytes,
                payloadSizeBytes));
        cachedBytes += chunkSizeBytes;
        logBundleCommit(bundle, chunkKey);
        return chunk;
    }

    private StagedChunk appendToBundle(Bundle bundle,
                                       StagedChunkKey chunkKey,
                                       Path inProgressFile,
                                       long chunkSizeBytes,
                                       long payloadSizeBytes) throws IOException {
        long payloadOffsetBytes = bundle.sizeBytes();
        try (FileChannel source = FileChannel.open(
                inProgressFile,
                StandardOpenOption.READ);
             FileChannel output = FileChannel.open(
                     bundle.bundleFile(),
                     StandardOpenOption.WRITE)) {
            output.position(payloadOffsetBytes);
            copyRange(
                    source,
                    output,
                    bundle.headerSizeBytes(),
                    chunkSizeBytes,
                    ByteBuffer.allocateDirect(COPY_BUFFER_BYTES));
        } catch (IOException | RuntimeException e) {
            truncate(bundle.bundleFile(), payloadOffsetBytes);
            throw e;
        }
        deleteFile(inProgressFile);

        bundle.setSizeBytes(payloadOffsetBytes + payloadSizeBytes);
        StagedChunk chunk = new StagedChunk(
                chunkKey,
                bundle.bundleFile(),
                chunkSizeBytes);
        bundle.chunkKeys().add(chunkKey);
        chunks.put(chunkKey, new CachedChunk(
                chunk,
                bundle.headerSizeBytes(),
                payloadOffsetBytes,
                payloadSizeBytes));
        cachedBytes += payloadSizeBytes;
        logBundleCommit(bundle, chunkKey);
        return chunk;
    }

    private void evictForCapacity(BundleKey targetBundle, long additionalBytes) {
        while (cachedBytes + additionalBytes > maxCacheBytes) {
            BundleKey oldest = bundles.keySet().stream()
                    .filter(key -> !key.equals(targetBundle))
                    .findFirst()
                    .orElse(null);
            if (oldest == null) {
                if (bundles.containsKey(targetBundle)) {
                    removeBundle(targetBundle, true);
                    continue;
                }
                throw new IllegalStateException(
                        "Staging bundle cannot fit within worker cache capacity");
            }
            removeBundle(oldest, true);
        }
    }

    private void removeMatchingBundles(Predicate<BundleKey> predicate) {
        List<BundleKey> matching = new ArrayList<>();
        for (BundleKey key : bundles.keySet()) {
            if (predicate.test(key)) {
                matching.add(key);
            }
        }
        matching.forEach(key -> removeBundle(key, true));
    }

    private void removeBundle(BundleKey key, boolean reportEvictions) {
        Bundle bundle = bundles.remove(key);
        if (bundle == null) {
            return;
        }
        cachedBytes -= bundle.sizeBytes();
        for (StagedChunkKey chunkKey : bundle.chunkKeys()) {
            chunks.remove(chunkKey);
        }
        if (reportEvictions) {
            evictedBundlesBySource
                    .computeIfAbsent(
                            key.sourceNodeId(),
                            ignored -> new ArrayList<>())
                    .add(key.stagingBundleId());
        }
        deleteFile(bundle.bundleFile());
        log.info("[staging] evicted bundle source={} file={} generation={} chunks={} bytes={}MB",
                shortId(key.sourceNodeId()),
                shortId(key.fileId()),
                shortId(key.generationId()),
                bundle.chunkKeys().size(),
                bundle.sizeBytes() / 1024 / 1024);
    }

    private boolean isValid(CachedChunk cachedChunk, Bundle bundle) {
        try {
            return Files.isReadable(bundle.bundleFile())
                    && Files.size(bundle.bundleFile()) == bundle.sizeBytes()
                    && cachedChunk.headerSizeBytes() == bundle.headerSizeBytes()
                    && cachedChunk.payloadOffsetBytes() >= bundle.headerSizeBytes()
                    && cachedChunk.payloadOffsetBytes() + cachedChunk.payloadSizeBytes()
                    <= bundle.sizeBytes();
        } catch (IOException e) {
            return false;
        }
    }

    private long findHeaderSize(Path chunkFile) throws IOException {
        try (FileChannel channel = FileChannel.open(chunkFile, StandardOpenOption.READ)) {
            ByteBuffer buffer = ByteBuffer.allocate(4096);
            long position = 0;
            while (position < channel.size()) {
                buffer.clear();
                channel.position(position);
                int read = channel.read(buffer);
                if (read == -1) {
                    break;
                }
                buffer.flip();
                for (int index = 0; index < read; index++) {
                    if (buffer.get(index) == '\n') {
                        return position + index + 1;
                    }
                }
                position += read;
            }
        }
        throw new IllegalStateException("Staged CSV chunk has no header line");
    }

    private boolean headersMatch(Bundle bundle,
                                 Path chunkFile,
                                 long headerSizeBytes) throws IOException {
        if (bundle.headerSizeBytes() != headerSizeBytes) {
            return false;
        }
        try (FileChannel existing = FileChannel.open(
                bundle.bundleFile(),
                StandardOpenOption.READ);
             FileChannel incoming = FileChannel.open(
                     chunkFile,
                     StandardOpenOption.READ)) {
            ByteBuffer existingBuffer = ByteBuffer.allocate(4096);
            ByteBuffer incomingBuffer = ByteBuffer.allocate(4096);
            long compared = 0;
            while (compared < headerSizeBytes) {
                int length = (int) Math.min(
                        existingBuffer.capacity(),
                        headerSizeBytes - compared);
                existingBuffer.clear().limit(length);
                incomingBuffer.clear().limit(length);
                existing.position(compared);
                incoming.position(compared);
                if (existing.read(existingBuffer) != length
                        || incoming.read(incomingBuffer) != length) {
                    return false;
                }
                existingBuffer.flip();
                incomingBuffer.flip();
                if (!existingBuffer.equals(incomingBuffer)) {
                    return false;
                }
                compared += length;
            }
            return true;
        }
    }

    private void copyRange(FileChannel source,
                           FileChannel output,
                           long startByte,
                           long endByte,
                           ByteBuffer buffer) throws IOException {
        source.position(startByte);
        long remaining = endByte - startByte;
        while (remaining > 0) {
            buffer.clear();
            buffer.limit((int) Math.min(buffer.capacity(), remaining));
            int read = source.read(buffer);
            if (read == -1) {
                throw new EOFException("Staged file ended before its indexed range");
            }
            buffer.flip();
            while (buffer.hasRemaining()) {
                output.write(buffer);
            }
            remaining -= read;
        }
    }

    private void truncate(Path file, long sizeBytes) {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.truncate(sizeBytes);
        } catch (IOException e) {
            log.warn("Failed to restore staging bundle {} to {} bytes: {}",
                    file, sizeBytes, e.getMessage());
        }
    }

    private void logBundleCommit(Bundle bundle, StagedChunkKey chunkKey) {
        log.info("[staging] appended chunk source={} file={} generation={} chunk={} bundleChunks={} bundleBytes={}MB",
                shortId(chunkKey.sourceNodeId()),
                shortId(chunkKey.chunkId().fileId()),
                shortId(chunkKey.chunkId().generationId()),
                chunkKey.chunkId().chunkIndex(),
                bundle.chunkKeys().size(),
                bundle.sizeBytes() / 1024 / 1024);
    }

    private String chunkFileStem(StagedChunkKey key) {
        return FILE_PREFIX
                + key.sourceNodeId() + "-"
                + key.chunkId().fileId() + "-"
                + key.chunkId().generationId() + "-"
                + key.chunkId().chunkIndex();
    }

    private String bundleFileStem(BundleKey key) {
        return FILE_PREFIX
                + key.sourceNodeId() + "-"
                + key.fileId() + "-"
                + key.generationId() + "-bundle";
    }

    private void deleteFile(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("Failed to delete staging cache file {}: {}", file, e.getMessage());
        }
    }

    private static Path createCacheDirectory(WorkerStagingProperties properties) {
        try {
            if (properties.getCacheDirectory().isBlank()) {
                return Files.createTempDirectory("tray-staging-cache-");
            }
            return Path.of(properties.getCacheDirectory());
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to create staging cache directory", e);
        }
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

    @Override
    public synchronized void destroy() {
        List<Path> bundleFiles = bundles.values().stream()
                .map(Bundle::bundleFile)
                .toList();
        chunks.clear();
        bundles.clear();
        evictedBundlesBySource.clear();
        cachedBytes = 0;
        bundleFiles.forEach(this::deleteFile);

        try (var files = Files.list(cacheDirectory)) {
            files.filter(path -> path.getFileName().toString().startsWith(FILE_PREFIX))
                    .forEach(this::deleteFile);
        } catch (IOException e) {
            log.warn("Failed to inspect staging cache directory {}: {}",
                    cacheDirectory, e.getMessage());
        }
        if (ownsCacheDirectory) {
            deleteFile(cacheDirectory);
        }
    }

    private record CachedChunk(
            StagedChunk chunk,
            long headerSizeBytes,
            long payloadOffsetBytes,
            long payloadSizeBytes
    ) {
    }
}
