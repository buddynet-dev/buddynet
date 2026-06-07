package com.amazon.aws.tray_app.source.task.web;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.task.dto.AssignedTaskChunk;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.io.CsvChunkStreamWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.UUID;

@Component
class ClaimedTaskChunkResponseFactory {

    private static final Logger log = LoggerFactory.getLogger(ClaimedTaskChunkResponseFactory.class);

    private final CsvChunkStreamWriter csvChunkStreamWriter;

    ClaimedTaskChunkResponseFactory(CsvChunkStreamWriter csvChunkStreamWriter) {
        this.csvChunkStreamWriter = csvChunkStreamWriter;
    }

    ResponseEntity<StreamingResponseBody> ok(TaskAssignmentResponse task,
                                             UUID workerId,
                                             AssignedTaskChunk assignment) {
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv"))
                .contentLength(contentLength(assignment));
        response.headers(headers -> headers.addAll(ClaimedTaskChunkHeaders.from(task)));
        return response.body(streamingBody(task.taskId(), workerId, assignment));
    }

    private StreamingResponseBody streamingBody(UUID taskId, UUID workerId, AssignedTaskChunk assignment) {
        return output -> {
            try {
                csvChunkStreamWriter.write(
                        assignment.sourceFile(),
                        assignment.headerBoundary(),
                        assignment.chunkBoundary(),
                        output);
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

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

}
