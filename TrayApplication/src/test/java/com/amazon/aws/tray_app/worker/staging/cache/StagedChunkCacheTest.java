package com.amazon.aws.tray_app.worker.staging.cache;

import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkId;
import com.amazon.aws.tray_app.source.chunking.staging.StagingBundleId;
import com.amazon.aws.tray_app.worker.staging.WorkerStagingProperties;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunk;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunkKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class StagedChunkCacheTest {

    private final UUID sourceNodeId = UUID.randomUUID();

    @TempDir
    Path tempDir;

    @Test
    void publish_makesOnlyCompleteChunkVisible() throws Exception {
        StagedChunkCache cache = cacheWithCapacity(1024);
        StagedChunkKey key = chunkKey(0);
        Path inProgress = cache.createInProgressFile(key);
        Files.writeString(inProgress, "id\n1\n");

        assertThat(cache.find(key)).isEmpty();

        StagedChunk published = cache.publish(key, inProgress, Files.size(inProgress));

        assertThat(inProgress).doesNotExist();
        assertThat(published.chunkFile()).exists();
        assertThat(cache.find(key)).contains(published);
        assertThat(cache.cachedBytes()).isEqualTo(published.sizeBytes());
    }

    @Test
    void publish_appendsGenerationChunksWithHeaderOnce() throws Exception {
        StagedChunkCache cache = cacheWithCapacity(1024);
        UUID fileId = UUID.randomUUID();
        UUID generationId = UUID.randomUUID();
        StagedChunkKey firstKey = chunkKey(fileId, generationId, 0);
        StagedChunkKey secondKey = chunkKey(fileId, generationId, 1);

        StagedChunk first = publish(cache, firstKey, "id\n1\n");
        StagedChunk second = publish(cache, secondKey, "id\n2\n");

        assertThat(second.chunkFile()).isEqualTo(first.chunkFile());
        assertThat(Files.readString(first.chunkFile())).isEqualTo("id\n1\n2\n");
        assertThat(cache.cachedBytes()).isEqualTo("id\n1\n2\n".length());
        Path materialized = cache.materialize(secondKey);
        try {
            assertThat(Files.readString(materialized)).isEqualTo("id\n2\n");
        } finally {
            Files.deleteIfExists(materialized);
        }
    }

    @Test
    void publish_evictsLeastRecentlyUsedBundleWhenCapacityIsExceeded() throws Exception {
        StagedChunkCache cache = cacheWithCapacity(8);
        StagedChunkKey firstKey = chunkKey(0);
        StagedChunkKey secondKey = chunkKey(1);
        StagedChunkKey thirdKey = chunkKey(2);
        StagedChunk first = publish(cache, firstKey, "h\n11");
        StagedChunk second = publish(cache, secondKey, "h\n22");

        assertThat(cache.find(firstKey)).contains(first);

        StagedChunk third = publish(cache, thirdKey, "h\n33");

        assertThat(cache.find(firstKey)).contains(first);
        assertThat(cache.find(secondKey)).isEmpty();
        assertThat(second.chunkFile()).doesNotExist();
        assertThat(cache.find(thirdKey)).contains(third);
        assertThat(cache.cachedBytes()).isEqualTo(8);
    }

    @Test
    void bundleEviction_reportsGenerationOnceForAllContainedChunks()
            throws Exception {
        StagedChunkCache cache = cacheWithCapacity(8);
        UUID fileId = UUID.randomUUID();
        UUID generationId = UUID.randomUUID();
        StagedChunkKey firstKey = chunkKey(fileId, generationId, 0);
        StagedChunkKey secondKey = chunkKey(fileId, generationId, 1);
        publish(cache, firstKey, "h\n11");
        publish(cache, secondKey, "h\n22");

        publish(cache, chunkKey(2), "h\n33");

        assertThat(cache.find(firstKey)).isEmpty();
        assertThat(cache.find(secondKey)).isEmpty();
        assertThat(cache.pollEvictedBundles(sourceNodeId))
                .containsExactly(new StagingBundleId(fileId, generationId));
        assertThat(cache.pollEvictedBundles(sourceNodeId)).isEmpty();
    }

    @Test
    void capacityEviction_reportsAllRemovedBundlesTogether() throws Exception {
        StagedChunkCache cache = cacheWithCapacity(12);
        StagedChunkKey firstKey = chunkKey(0);
        StagedChunkKey secondKey = chunkKey(1);
        StagedChunkKey thirdKey = chunkKey(2);
        publish(cache, firstKey, "h\n11");
        publish(cache, secondKey, "h\n22");
        publish(cache, thirdKey, "h\n33");

        publish(cache, chunkKey(3), "h\n12345678");

        assertThat(cache.pollEvictedBundles(sourceNodeId))
                .containsExactly(
                        StagingBundleId.from(firstKey.chunkId()),
                        StagingBundleId.from(secondKey.chunkId()),
                        StagingBundleId.from(thirdKey.chunkId()));
    }

    @Test
    void invalidateGeneration_deletesOnlyMatchingGeneration() throws Exception {
        StagedChunkCache cache = cacheWithCapacity(1024);
        UUID fileId = UUID.randomUUID();
        UUID firstGeneration = UUID.randomUUID();
        UUID secondGeneration = UUID.randomUUID();
        StagedChunkKey firstKey = new StagedChunkKey(
                sourceNodeId,
                new StagingChunkId(fileId, firstGeneration, 0));
        StagedChunkKey secondKey = new StagedChunkKey(
                sourceNodeId,
                new StagingChunkId(fileId, secondGeneration, 0));
        StagedChunk first = publish(cache, firstKey, "id\nfirst");
        StagedChunk second = publish(cache, secondKey, "id\nsecond");

        cache.invalidateGeneration(sourceNodeId, fileId, firstGeneration);

        assertThat(cache.find(firstKey)).isEmpty();
        assertThat(first.chunkFile()).doesNotExist();
        assertThat(cache.find(secondKey)).contains(second);
    }

    @Test
    void publish_newGenerationRemovesOlderGenerationForSameSourceFile()
            throws Exception {
        StagedChunkCache cache = cacheWithCapacity(1024);
        UUID fileId = UUID.randomUUID();
        StagedChunkKey oldKey = new StagedChunkKey(
                sourceNodeId,
                new StagingChunkId(fileId, UUID.randomUUID(), 0));
        StagedChunkKey newKey = new StagedChunkKey(
                sourceNodeId,
                new StagingChunkId(fileId, UUID.randomUUID(), 0));
        StagedChunk oldChunk = publish(cache, oldKey, "id\nold");

        StagedChunk newChunk = publish(cache, newKey, "id\nnew");

        assertThat(cache.find(oldKey)).isEmpty();
        assertThat(oldChunk.chunkFile()).doesNotExist();
        assertThat(cache.find(newKey)).contains(newChunk);
        assertThat(cache.cachedBytes()).isEqualTo(newChunk.sizeBytes());
    }

    @Test
    void invalidateSource_deletesAllChunksAndPendingEvictionsForSource()
            throws Exception {
        StagedChunkCache cache = cacheWithCapacity(1024);
        UUID otherSource = UUID.randomUUID();
        StagedChunkKey sourceKey = chunkKey(0);
        StagedChunkKey otherKey = new StagedChunkKey(
                otherSource,
                new StagingChunkId(UUID.randomUUID(), UUID.randomUUID(), 0));
        Path sourceFile = publish(cache, sourceKey, "id\nsource").chunkFile();
        Path otherFile = publish(cache, otherKey, "id\nother").chunkFile();

        cache.invalidateSource(sourceKey.sourceNodeId());

        assertThat(cache.find(sourceKey)).isEmpty();
        assertThat(sourceFile).doesNotExist();
        assertThat(cache.find(otherKey)).isPresent();
        assertThat(otherFile).exists();
        assertThat(cache.pollEvictedBundles(sourceKey.sourceNodeId())).isEmpty();
    }

    @Test
    void find_removesCacheEntryWhenFileWasModified() throws Exception {
        StagedChunkCache cache = cacheWithCapacity(1024);
        StagedChunkKey key = chunkKey(0);
        StagedChunk staged = publish(cache, key, "id\n1\n");
        Files.writeString(staged.chunkFile(), "corrupted");

        assertThat(cache.find(key)).isEmpty();
        assertThat(staged.chunkFile()).doesNotExist();
        assertThat(cache.cachedBytes()).isZero();
    }

    private StagedChunk publish(StagedChunkCache cache,
                                StagedChunkKey key,
                                String content) throws Exception {
        Path inProgress = cache.createInProgressFile(key);
        Files.writeString(inProgress, content);
        return cache.publish(key, inProgress, Files.size(inProgress));
    }

    private StagedChunkCache cacheWithCapacity(long bytes) {
        WorkerStagingProperties properties = new WorkerStagingProperties();
        properties.setCacheDirectory(tempDir.toString());
        properties.setMaxCacheSize(DataSize.ofBytes(bytes));
        return new StagedChunkCache(properties);
    }

    private StagedChunkKey chunkKey(int index) {
        return chunkKey(UUID.randomUUID(), UUID.randomUUID(), index);
    }

    private StagedChunkKey chunkKey(UUID fileId,
                                    UUID generationId,
                                    int index) {
        return new StagedChunkKey(
                sourceNodeId,
                new StagingChunkId(fileId, generationId, index));
    }
}
