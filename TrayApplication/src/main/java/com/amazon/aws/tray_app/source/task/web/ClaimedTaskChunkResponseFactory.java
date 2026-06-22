package com.amazon.aws.tray_app.source.task.web;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.config.BenchmarkProperties;
import com.amazon.aws.tray_app.source.task.dto.AssignedTaskChunk;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.transfer.ClaimedTaskChunkHeaders;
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
class ClaimedTaskChunkResponseFactory {

    private static final Logger log = LoggerFactory.getLogger(ClaimedTaskChunkResponseFactory.class);
    private final CsvChunkStreamWriter csvChunkStreamWriter;
    private final ChunkTransferWriter chunkTransferWriter;
    private final UUID sourceNodeId;
    private final BenchmarkProperties benchmarkProperties;

    ClaimedTaskChunkResponseFactory(CsvChunkStreamWriter csvChunkStreamWriter,
                                    ChunkTransferWriter chunkTransferWriter,
                                    NodeIdentityService nodeIdentityService,
                                    BenchmarkProperties benchmarkProperties) {
        this.csvChunkStreamWriter = csvChunkStreamWriter;
        this.chunkTransferWriter = chunkTransferWriter;
        this.sourceNodeId = nodeIdentityService.getNodeId();
        this.benchmarkProperties = benchmarkProperties;
    }

    ResponseEntity<StreamingResponseBody> ok(TaskAssignmentResponse task,
                                              UUID workerId,
                                              AssignedTaskChunk assignment,
                                              String acceptEncoding,
                                              boolean includeChunk,
                                              Runnable releaseAssignment) {
        ChunkTransferEncoding encoding = ChunkTransferEncoding.preferred(acceptEncoding);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv"));
        if (includeChunk && encoding.isCompressed()) {
            response.header(HttpHeaders.CONTENT_ENCODING, encoding.contentEncoding())
                    .header(HttpHeaders.VARY, HttpHeaders.ACCEPT_ENCODING);
        } else if (includeChunk) {
            response.contentLength(contentLength(assignment));
        }
        response.headers(headers -> headers.addAll(ClaimedTaskChunkHeaders.from(task)));
        response.headers(headers -> WorkerWorkHeaders.addResponseHeaders(
                headers,
                WorkerWorkType.EXECUTION,
                sourceNodeId,
                includeChunk));
        return response.body(streamingBody(
                task.taskId(),
                workerId,
                assignment,
                encoding,
                includeChunk,
                releaseAssignment));
    }

    private StreamingResponseBody streamingBody(UUID taskId,
                                                 UUID workerId,
                                                 AssignedTaskChunk assignment,
                                                 ChunkTransferEncoding encoding,
                                                 boolean includeChunk,
                                                 Runnable releaseAssignment) {
        return output -> {
            if (!includeChunk) {
                return;
            }
            long started = System.nanoTime();
            long rawBytes = contentLength(assignment);
            try {
                long wireBytes = chunkTransferWriter.write(output, encoding, chunkOutput -> {
                    if (assignment.preparedChunkFile() != null) {
                        csvChunkStreamWriter.writePrepared(
                                assignment.preparedChunkFile(),
                                chunkOutput);
                    } else {
                        csvChunkStreamWriter.write(
                                assignment.sourceFile(),
                                assignment.headerBoundary(),
                                assignment.chunkBoundary(),
                                chunkOutput);
                    }
                });
                if (benchmarkProperties.isEnabled()) {
                    log.info("[benchmark] source chunk stream task={} worker={} encoding={} rawBytes={}MB wireBytes={}MB stream={}ms",
                            shortId(taskId),
                            shortId(workerId),
                            encoding.logName(),
                            rawBytes / 1024 / 1024,
                            wireBytes / 1024 / 1024,
                            (System.nanoTime() - started) / 1_000_000);
                }
            } catch (Exception e) {
                releaseAfterStreamFailure(releaseAssignment, e);
                log.warn("Streaming chunk for task {} to worker {} failed: {}",
                        shortId(taskId), shortId(workerId), e.getMessage());
                throw e;
            }
        };
    }

    private void releaseAfterStreamFailure(Runnable releaseAssignment,
                                           Exception streamFailure) {
        try {
            releaseAssignment.run();
        } catch (RuntimeException releaseFailure) {
            streamFailure.addSuppressed(releaseFailure);
        }
    }

    private long contentLength(AssignedTaskChunk assignment) {
        return rangeLength(assignment.headerBoundary()) + rangeLength(assignment.chunkBoundary());
    }

    private long rangeLength(ChunkBoundary boundary) {
        return boundary.endByte() - boundary.startByte();
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

}
