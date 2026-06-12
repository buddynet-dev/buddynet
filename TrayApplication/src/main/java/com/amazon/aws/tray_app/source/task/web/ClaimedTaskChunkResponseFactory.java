package com.amazon.aws.tray_app.source.task.web;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.task.dto.AssignedTaskChunk;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.transfer.ChunkTransferEncoding;
import com.amazon.aws.tray_app.source.task.transfer.ClaimedTaskChunkHeaders;
import com.amazon.aws.tray_app.source.task.transfer.CountingOutputStream;
import com.amazon.aws.tray_app.source.task.transfer.FastGzipOutputStream;
import com.amazon.aws.tray_app.utils.io.CsvChunkStreamWriter;
import com.github.luben.zstd.ZstdOutputStreamNoFinalizer;
import net.jpountz.lz4.LZ4FrameOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.OutputStream;
import java.util.UUID;

@Component
class ClaimedTaskChunkResponseFactory {

    private static final Logger log = LoggerFactory.getLogger(ClaimedTaskChunkResponseFactory.class);
    private static final int ZSTD_COMPRESSION_LEVEL = 1;
    private final CsvChunkStreamWriter csvChunkStreamWriter;

    ClaimedTaskChunkResponseFactory(CsvChunkStreamWriter csvChunkStreamWriter) {
        this.csvChunkStreamWriter = csvChunkStreamWriter;
    }

    ResponseEntity<StreamingResponseBody> ok(TaskAssignmentResponse task,
                                             UUID workerId,
                                             AssignedTaskChunk assignment,
                                             String acceptEncoding) {
        ChunkTransferEncoding encoding = ChunkTransferEncoding.preferred(acceptEncoding);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv"));
        if (encoding.isCompressed()) {
            response.header(HttpHeaders.CONTENT_ENCODING, encoding.contentEncoding())
                    .header(HttpHeaders.VARY, HttpHeaders.ACCEPT_ENCODING);
        } else {
            response.contentLength(contentLength(assignment));
        }
        response.headers(headers -> headers.addAll(ClaimedTaskChunkHeaders.from(task)));
        return response.body(streamingBody(task.taskId(), workerId, assignment, encoding));
    }

    private StreamingResponseBody streamingBody(UUID taskId,
                                                UUID workerId,
                                                AssignedTaskChunk assignment,
                                                ChunkTransferEncoding encoding) {
        return output -> {
            long started = System.nanoTime();
            long rawBytes = contentLength(assignment);
            CountingOutputStream countedOutput = new CountingOutputStream(output);
            try {
                OutputStream chunkOutput = encodedOutput(countedOutput, encoding);
                try {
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
                } catch (Exception e) {
                    finishAfterFailure(chunkOutput, encoding, e);
                    throw e;
                }
                finishEncodedOutput(chunkOutput, encoding);
                log.info("[benchmark] source chunk stream task={} worker={} encoding={} rawBytes={}MB wireBytes={}MB stream={}ms",
                        shortId(taskId),
                        shortId(workerId),
                        encoding.logName(),
                        rawBytes / 1024 / 1024,
                        countedOutput.bytesWritten() / 1024 / 1024,
                        (System.nanoTime() - started) / 1_000_000);
            } catch (Exception e) {
                log.warn("Streaming chunk for task {} to worker {} failed: {}",
                        shortId(taskId), shortId(workerId), e.getMessage());
                throw e;
            }
        };
    }

    private long contentLength(AssignedTaskChunk assignment) {
        return rangeLength(assignment.headerBoundary()) + rangeLength(assignment.chunkBoundary());
    }

    private long rangeLength(ChunkBoundary boundary) {
        return boundary.endByte() - boundary.startByte();
    }

    private OutputStream encodedOutput(OutputStream output, ChunkTransferEncoding encoding) throws java.io.IOException {
        return switch (encoding) {
            case ZSTD -> new ZstdOutputStreamNoFinalizer(output, ZSTD_COMPRESSION_LEVEL);
            case LZ4 -> new LZ4FrameOutputStream(output);
            case GZIP -> new FastGzipOutputStream(output);
            case NONE -> output;
        };
    }

    private void finishAfterFailure(OutputStream output,
                                    ChunkTransferEncoding encoding,
                                    Exception failure) {
        try {
            finishEncodedOutput(output, encoding);
        } catch (Exception cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
    }

    private void finishEncodedOutput(OutputStream output,
                                     ChunkTransferEncoding encoding) throws java.io.IOException {
        if (encoding == ChunkTransferEncoding.ZSTD) {
            ((ZstdOutputStreamNoFinalizer) output).closeWithoutClosingParentStream();
        } else if (encoding.isCompressed()) {
            output.close();
        } else {
            output.flush();
        }
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

}
