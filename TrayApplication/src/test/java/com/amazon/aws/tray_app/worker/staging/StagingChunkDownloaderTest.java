package com.amazon.aws.tray_app.worker.staging;

import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkHeaders;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkId;
import com.amazon.aws.tray_app.worker.staging.cache.StagedChunkCache;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunk;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunkKey;
import com.amazon.aws.tray_app.worker.transfer.ChunkInputDecoder;
import com.github.luben.zstd.ZstdOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class StagingChunkDownloaderTest {

    @TempDir
    Path tempDir;

    private final UUID sourceNodeId = UUID.randomUUID();
    private StagedChunkCache cache;
    private StagingChunkDownloader downloader;

    @BeforeEach
    void setUp() {
        WorkerStagingProperties properties = new WorkerStagingProperties();
        properties.setCacheDirectory(tempDir.toString());
        properties.setMaxCacheSize(DataSize.ofMegabytes(1));
        cache = new StagedChunkCache(properties);
        downloader = new StagingChunkDownloader(cache, new ChunkInputDecoder());
    }

    @Test
    void download_validZstdResponse_publishesDecodedChunk() throws Exception {
        StagingChunkId id = chunkId();
        byte[] decoded = "id\n1\n".getBytes(StandardCharsets.UTF_8);
        MockClientHttpResponse response = response(id, decoded.length, zstd(decoded));
        response.getHeaders().set("Content-Encoding", "zstd");

        Optional<StagedChunk> result = downloader.download(
                sourceNodeId,
                response,
                () -> false);

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().key())
                .isEqualTo(new StagedChunkKey(sourceNodeId, id));
        assertThat(Files.readAllBytes(result.orElseThrow().chunkFile()))
                .isEqualTo(decoded);
        assertThat(partFiles()).isZero();
    }

    @Test
    void download_truncatedDecodedContent_discardsPartialFile() throws Exception {
        StagingChunkId id = chunkId();
        byte[] decoded = "short".getBytes(StandardCharsets.UTF_8);
        MockClientHttpResponse response = response(id, decoded.length + 5, zstd(decoded));
        response.getHeaders().set("Content-Encoding", "zstd");

        assertThat(downloader.download(
                sourceNodeId,
                response,
                () -> false)).isEmpty();

        assertThat(cache.find(new StagedChunkKey(sourceNodeId, id))).isEmpty();
        assertThat(partFiles()).isZero();
    }

    @Test
    void download_whenCancelled_discardsPartialFile() throws Exception {
        StagingChunkId id = chunkId();
        byte[] decoded = "id\n1\n".getBytes(StandardCharsets.UTF_8);
        MockClientHttpResponse response = response(id, decoded.length, zstd(decoded));
        response.getHeaders().set("Content-Encoding", "zstd");

        assertThat(downloader.download(
                sourceNodeId,
                response,
                () -> true)).isEmpty();

        assertThat(cache.find(new StagedChunkKey(sourceNodeId, id))).isEmpty();
        assertThat(partFiles()).isZero();
    }

    @Test
    void download_whenAlreadyCached_doesNotReplacePublishedFile() throws Exception {
        StagingChunkId id = chunkId();
        StagedChunkKey key = new StagedChunkKey(sourceNodeId, id);
        Path inProgress = cache.createInProgressFile(key);
        Files.writeString(inProgress, "id\ncached\n");
        StagedChunk cached = cache.publish(key, inProgress, Files.size(inProgress));
        MockClientHttpResponse response = response(id, cached.sizeBytes(), new byte[0]);

        Optional<StagedChunk> result = downloader.download(
                sourceNodeId,
                response,
                () -> false);

        assertThat(result).contains(cached);
        assertThat(Files.readString(cached.chunkFile())).isEqualTo("id\ncached\n");
    }

    @Test
    void download_sameGeneration_appendsPayloadsIntoOneBundle() throws Exception {
        UUID fileId = UUID.randomUUID();
        UUID generationId = UUID.randomUUID();
        StagingChunkId firstId = new StagingChunkId(fileId, generationId, 0);
        StagingChunkId secondId = new StagingChunkId(fileId, generationId, 1);
        byte[] first = "id\n1\n".getBytes(StandardCharsets.UTF_8);
        byte[] second = "id\n2\n".getBytes(StandardCharsets.UTF_8);

        StagedChunk firstChunk = downloader.download(
                sourceNodeId,
                response(firstId, first.length, first),
                () -> false).orElseThrow();
        StagedChunk secondChunk = downloader.download(
                sourceNodeId,
                response(secondId, second.length, second),
                () -> false).orElseThrow();

        assertThat(secondChunk.chunkFile()).isEqualTo(firstChunk.chunkFile());
        assertThat(Files.readString(firstChunk.chunkFile())).isEqualTo("id\n1\n2\n");
        assertThat(cache.size()).isEqualTo(2);
        assertThat(cache.cachedBytes()).isEqualTo("id\n1\n2\n".length());
    }

    private MockClientHttpResponse response(
            StagingChunkId id,
            long decodedSize,
            byte[] body) {
        MockClientHttpResponse response =
                new MockClientHttpResponse(body, HttpStatus.OK);
        response.getHeaders().addAll(StagingChunkHeaders.from(id, decodedSize));
        return response;
    }

    private byte[] zstd(byte[] content) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZstdOutputStream zstd = new ZstdOutputStream(output, 1)) {
            zstd.write(content);
        }
        return output.toByteArray();
    }

    private long partFiles() throws Exception {
        try (var files = Files.list(tempDir)) {
            return files.filter(path -> path.toString().endsWith(".part")).count();
        }
    }

    private StagingChunkId chunkId() {
        return new StagingChunkId(UUID.randomUUID(), UUID.randomUUID(), 0);
    }
}
