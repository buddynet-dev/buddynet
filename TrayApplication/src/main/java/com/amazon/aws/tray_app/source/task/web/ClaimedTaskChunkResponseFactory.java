package com.amazon.aws.tray_app.source.task.web;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.task.dto.AssignedTaskChunk;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.io.CsvChunkStreamWriter;
import net.jpountz.lz4.LZ4FrameOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.OutputStream;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

@Component
class ClaimedTaskChunkResponseFactory {

    private static final Logger log = LoggerFactory.getLogger(ClaimedTaskChunkResponseFactory.class);
    private static final int GZIP_BUFFER_BYTES = 1024 * 1024;

    private final CsvChunkStreamWriter csvChunkStreamWriter;

    ClaimedTaskChunkResponseFactory(CsvChunkStreamWriter csvChunkStreamWriter) {
        this.csvChunkStreamWriter = csvChunkStreamWriter;
    }

    ResponseEntity<StreamingResponseBody> ok(TaskAssignmentResponse task,
                                             UUID workerId,
                                             AssignedTaskChunk assignment,
                                             String acceptEncoding) {
        ChunkTransferEncoding encoding = preferredEncoding(acceptEncoding);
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
                csvChunkStreamWriter.write(
                        assignment.sourceFile(),
                        assignment.headerBoundary(),
                        assignment.chunkBoundary(),
                        chunkOutput);
                if (chunkOutput instanceof GZIPOutputStream gzipOutput) {
                    gzipOutput.finish();
                } else if (chunkOutput instanceof LZ4FrameOutputStream lz4Output) {
                    lz4Output.close();
                } else {
                    chunkOutput.flush();
                }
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
            case LZ4 -> new LZ4FrameOutputStream(output);
            case GZIP -> new FastGzipOutputStream(output);
            case NONE -> output;
        };
    }

    private ChunkTransferEncoding preferredEncoding(String acceptEncoding) {
        if (acceptEncoding == null) {
            return ChunkTransferEncoding.NONE;
        }
        String normalized = acceptEncoding.toLowerCase(Locale.ROOT);
        if (normalized.contains("lz4")) {
            return ChunkTransferEncoding.LZ4;
        }
        if (normalized.contains("gzip")) {
            return ChunkTransferEncoding.GZIP;
        }
        return ChunkTransferEncoding.NONE;
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

    private static final class CountingOutputStream extends OutputStream {

        private final OutputStream delegate;
        private long bytesWritten;

        private CountingOutputStream(OutputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public void write(int value) throws java.io.IOException {
            delegate.write(value);
            bytesWritten++;
        }

        @Override
        public void write(byte[] buffer, int offset, int length) throws java.io.IOException {
            delegate.write(buffer, offset, length);
            bytesWritten += length;
        }

        @Override
        public void flush() throws java.io.IOException {
            delegate.flush();
        }

        private long bytesWritten() {
            return bytesWritten;
        }
    }

    private static final class FastGzipOutputStream extends GZIPOutputStream {

        private FastGzipOutputStream(OutputStream output) throws java.io.IOException {
            super(output, GZIP_BUFFER_BYTES);
            def.setLevel(Deflater.BEST_SPEED);
        }
    }

    private enum ChunkTransferEncoding {
        LZ4("lz4", "lz4"),
        GZIP("gzip", "gzip"),
        NONE(null, "none");

        private final String contentEncoding;
        private final String logName;

        ChunkTransferEncoding(String contentEncoding, String logName) {
            this.contentEncoding = contentEncoding;
            this.logName = logName;
        }

        private boolean isCompressed() {
            return contentEncoding != null;
        }

        private String contentEncoding() {
            return contentEncoding;
        }

        private String logName() {
            return logName;
        }
    }

}
