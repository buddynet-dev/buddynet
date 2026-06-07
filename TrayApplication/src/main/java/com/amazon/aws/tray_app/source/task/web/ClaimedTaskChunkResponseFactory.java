package com.amazon.aws.tray_app.source.task.web;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.task.dto.AssignedTaskChunk;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.io.CsvChunkStreamWriter;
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
import java.util.zip.GZIPOutputStream;

@Component
class ClaimedTaskChunkResponseFactory {

    private static final Logger log = LoggerFactory.getLogger(ClaimedTaskChunkResponseFactory.class);

    private final CsvChunkStreamWriter csvChunkStreamWriter;

    ClaimedTaskChunkResponseFactory(CsvChunkStreamWriter csvChunkStreamWriter) {
        this.csvChunkStreamWriter = csvChunkStreamWriter;
    }

    ResponseEntity<StreamingResponseBody> ok(TaskAssignmentResponse task,
                                             UUID workerId,
                                             AssignedTaskChunk assignment,
                                             String acceptEncoding) {
        boolean gzip = acceptsGzip(acceptEncoding);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv"));
        if (gzip) {
            response.header(HttpHeaders.CONTENT_ENCODING, "gzip")
                    .header(HttpHeaders.VARY, HttpHeaders.ACCEPT_ENCODING);
        } else {
            response.contentLength(contentLength(assignment));
        }
        response.headers(headers -> headers.addAll(ClaimedTaskChunkHeaders.from(task)));
        return response.body(streamingBody(task.taskId(), workerId, assignment, gzip));
    }

    private StreamingResponseBody streamingBody(UUID taskId,
                                                UUID workerId,
                                                AssignedTaskChunk assignment,
                                                boolean gzip) {
        return output -> {
            try {
                OutputStream chunkOutput = output;
                if (gzip) {
                    chunkOutput = new GZIPOutputStream(output);
                }
                csvChunkStreamWriter.write(
                        assignment.sourceFile(),
                        assignment.headerBoundary(),
                        assignment.chunkBoundary(),
                        chunkOutput);
                if (chunkOutput instanceof GZIPOutputStream gzipOutput) {
                    gzipOutput.finish();
                }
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

    private boolean acceptsGzip(String acceptEncoding) {
        return acceptEncoding != null && acceptEncoding.toLowerCase(Locale.ROOT).contains("gzip");
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

}
