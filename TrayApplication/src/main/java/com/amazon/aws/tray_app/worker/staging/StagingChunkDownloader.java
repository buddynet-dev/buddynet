package com.amazon.aws.tray_app.worker.staging;

import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkHeaders;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkId;
import com.amazon.aws.tray_app.worker.staging.cache.StagedChunkCache;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunk;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunkKey;
import com.amazon.aws.tray_app.worker.transfer.ChunkInputDecoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Downloads and decodes one source staging chunk into the worker cache.
 */
@Component
public class StagingChunkDownloader {

    private static final Logger log = LoggerFactory.getLogger(StagingChunkDownloader.class);
    private static final int DOWNLOAD_BUFFER_BYTES = 1024 * 1024;
    private final StagedChunkCache cache;
    private final ChunkInputDecoder inputDecoder;

    public StagingChunkDownloader(StagedChunkCache cache,
                                  ChunkInputDecoder inputDecoder) {
        this.cache = cache;
        this.inputDecoder = inputDecoder;
    }

    public Optional<StagedChunk> download(
            UUID sourceNodeId,
            ClientHttpResponse response,
            BooleanSupplier cancellationRequested) {
        StagingChunkId chunkId = StagingChunkHeaders.toChunkId(response.getHeaders());
        long expectedSizeBytes = StagingChunkHeaders.sizeBytes(response.getHeaders());
        StagedChunkKey key = new StagedChunkKey(sourceNodeId, chunkId);
        Optional<StagedChunk> cached = cache.find(key);
        if (cached.isPresent()) {
            log.info("[staging] worker cache hit source={} file={} generation={} chunk={}",
                    shortId(sourceNodeId),
                    shortId(chunkId.fileId()),
                    shortId(chunkId.generationId()),
                    chunkId.chunkIndex());
            return cached;
        }
        if (!cache.canStore(expectedSizeBytes)) {
            log.warn("[staging] skipping file={} generation={} chunk={} because {} bytes exceeds cache capacity",
                    shortId(chunkId.fileId()),
                    shortId(chunkId.generationId()),
                    chunkId.chunkIndex(),
                    expectedSizeBytes);
            return Optional.empty();
        }

        Path inProgressFile = cache.createInProgressFile(key);
        String encoding = contentEncoding(response);
        long started = System.nanoTime();
        log.info("[staging] worker download started source={} file={} generation={} chunk={} encoding={} expectedRawBytes={}MB",
                shortId(sourceNodeId),
                shortId(chunkId.fileId()),
                shortId(chunkId.generationId()),
                chunkId.chunkIndex(),
                encoding,
                expectedSizeBytes / 1024 / 1024);
        try {
            try (InputStream input = inputDecoder.decode(response, response.getBody());
                 OutputStream output = Files.newOutputStream(
                         inProgressFile,
                         StandardOpenOption.WRITE,
                         StandardOpenOption.TRUNCATE_EXISTING)) {
                long downloadedBytes =
                        copyDecodedChunk(input, output, cancellationRequested);
                if (downloadedBytes != expectedSizeBytes) {
                    throw new IOException(
                            "Decoded staging chunk size mismatch: expected "
                                    + expectedSizeBytes
                                    + " but received "
                                    + downloadedBytes);
                }
                StagedChunk staged = cache.publish(
                        key,
                        inProgressFile,
                        expectedSizeBytes);
                log.info("[staging] worker download complete source={} file={} generation={} chunk={} encoding={} decodedBytes={}MB downloadDecodeAndWrite={}ms",
                        shortId(sourceNodeId),
                        shortId(chunkId.fileId()),
                        shortId(chunkId.generationId()),
                        chunkId.chunkIndex(),
                        encoding,
                        downloadedBytes / 1024 / 1024,
                        (System.nanoTime() - started) / 1_000_000);
                return Optional.of(staged);
            }
        } catch (UncheckedIOException
                 | IllegalArgumentException
                 | IllegalStateException e) {
            if (cancellationRequested.getAsBoolean()
                    || Thread.currentThread().isInterrupted()) {
                log.debug("[staging] worker download cancelled source={} file={} generation={} chunk={} encoding={} elapsed={}ms",
                        shortId(sourceNodeId),
                        shortId(chunkId.fileId()),
                        shortId(chunkId.generationId()),
                        chunkId.chunkIndex(),
                        encoding,
                        (System.nanoTime() - started) / 1_000_000);
            } else {
                log.warn("[staging] worker download failed source={} file={} generation={} chunk={} encoding={} elapsed={}ms: {}",
                        shortId(sourceNodeId),
                        shortId(chunkId.fileId()),
                        shortId(chunkId.generationId()),
                        chunkId.chunkIndex(),
                        encoding,
                        (System.nanoTime() - started) / 1_000_000,
                        e.getMessage());
            }
            return Optional.empty();
        } catch (IOException e) {
            if (!cancellationRequested.getAsBoolean()
                    && !Thread.currentThread().isInterrupted()) {
                log.warn("[staging] worker download failed source={} file={} generation={} chunk={} encoding={} elapsed={}ms: {}",
                        shortId(sourceNodeId),
                        shortId(chunkId.fileId()),
                        shortId(chunkId.generationId()),
                        chunkId.chunkIndex(),
                        encoding,
                        (System.nanoTime() - started) / 1_000_000,
                        e.getMessage());
            }
            return Optional.empty();
        } finally {
            cache.discardInProgress(inProgressFile);
        }
    }

    private long copyDecodedChunk(InputStream input,
                                  OutputStream output,
                                  BooleanSupplier cancellationRequested) throws IOException {
        byte[] buffer = new byte[DOWNLOAD_BUFFER_BYTES];
        long copiedBytes = 0;
        while (true) {
            abortIfRequested(cancellationRequested);
            int read = input.read(buffer);
            if (read == -1) {
                return copiedBytes;
            }
            output.write(buffer, 0, read);
            copiedBytes += read;
        }
    }

    private void abortIfRequested(BooleanSupplier cancellationRequested)
            throws InterruptedIOException {
        if (cancellationRequested.getAsBoolean()
                || Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Staging download cancelled");
        }
    }

    private String contentEncoding(ClientHttpResponse response) {
        String encoding =
                response.getHeaders().getFirst(HttpHeaders.CONTENT_ENCODING);
        return encoding == null || encoding.isBlank()
                ? "none"
                : encoding;
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

}
