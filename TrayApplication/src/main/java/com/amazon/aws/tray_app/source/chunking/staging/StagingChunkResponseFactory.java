package com.amazon.aws.tray_app.source.chunking.staging;

import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunk;
import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.source.transfer.ChunkTransferEncoding;
import com.amazon.aws.tray_app.source.transfer.ChunkTransferWriter;
import com.amazon.aws.tray_app.utils.io.CsvChunkStreamWriter;
import com.amazon.aws.tray_app.worker.assignment.WorkerWorkHeaders;
import com.amazon.aws.tray_app.worker.assignment.WorkerWorkType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.UUID;

@Component
public class StagingChunkResponseFactory {

    private static final Logger log = LoggerFactory.getLogger(StagingChunkResponseFactory.class);

    private final CsvChunkStreamWriter csvChunkStreamWriter;
    private final ChunkTransferWriter chunkTransferWriter;
    private final UUID sourceNodeId;

    public StagingChunkResponseFactory(CsvChunkStreamWriter csvChunkStreamWriter,
                                       ChunkTransferWriter chunkTransferWriter,
                                       NodeIdentityService nodeIdentityService) {
        this.csvChunkStreamWriter = csvChunkStreamWriter;
        this.chunkTransferWriter = chunkTransferWriter;
        this.sourceNodeId = nodeIdentityService.getNodeId();
    }

    public ResponseEntity<StreamingResponseBody> ok(PreparedCsvChunk chunk,
                                                     UUID workerId,
                                                     String acceptEncoding,
                                                     Runnable releaseReservation) {
        ChunkTransferEncoding encoding = ChunkTransferEncoding.preferred(acceptEncoding);
        log.info("[staging] source assigned worker={} file={} generation={} chunk={} encoding={} rawBytes={}MB",
                shortId(workerId),
                shortId(chunk.id().fileId()),
                shortId(chunk.id().generationId()),
                chunk.id().chunkIndex(),
                encoding.logName(),
                chunk.sizeBytes() / 1024 / 1024);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv"));
        if (encoding.isCompressed()) {
            response.header(HttpHeaders.CONTENT_ENCODING, encoding.contentEncoding())
                    .header(HttpHeaders.VARY, HttpHeaders.ACCEPT_ENCODING);
        } else {
            response.contentLength(chunk.sizeBytes());
        }
        response.headers(headers -> headers.addAll(
                StagingChunkHeaders.from(chunk.id(), chunk.sizeBytes())));
        response.headers(headers -> WorkerWorkHeaders.addResponseHeaders(
                headers,
                WorkerWorkType.STAGING,
                sourceNodeId,
                true));
        return response.body(output -> stream(
                chunk,
                workerId,
                encoding,
                output,
                releaseReservation));
    }

    private void stream(PreparedCsvChunk chunk,
                        UUID workerId,
                        ChunkTransferEncoding encoding,
                        java.io.OutputStream output,
                        Runnable releaseReservation) throws java.io.IOException {
        long started = System.nanoTime();
        log.info("[staging] source transfer started worker={} file={} generation={} chunk={} encoding={}",
                shortId(workerId),
                shortId(chunk.id().fileId()),
                shortId(chunk.id().generationId()),
                chunk.id().chunkIndex(),
                encoding.logName());
        try {
            long wireBytes = chunkTransferWriter.write(
                    output,
                    encoding,
                    chunkOutput -> csvChunkStreamWriter.writePrepared(
                            chunk.chunkFile(),
                            chunkOutput));
            log.info("[staging] source transfer complete worker={} file={} generation={} chunk={} encoding={} rawBytes={}MB wireBytes={}MB compressionAndNetwork={}ms",
                    shortId(workerId),
                    shortId(chunk.id().fileId()),
                    shortId(chunk.id().generationId()),
                    chunk.id().chunkIndex(),
                    encoding.logName(),
                    chunk.sizeBytes() / 1024 / 1024,
                    wireBytes / 1024 / 1024,
                    (System.nanoTime() - started) / 1_000_000);
        } catch (Exception e) {
            try {
                releaseReservation.run();
            } catch (RuntimeException releaseFailure) {
                e.addSuppressed(releaseFailure);
            }
            log.warn("[staging] source transfer failed worker={} file={} generation={} chunk={} encoding={} elapsed={}ms: {}",
                    shortId(workerId),
                    shortId(chunk.id().fileId()),
                    shortId(chunk.id().generationId()),
                    chunk.id().chunkIndex(),
                    encoding.logName(),
                    (System.nanoTime() - started) / 1_000_000,
                    e.getMessage());
            throw e;
        }
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }
}
