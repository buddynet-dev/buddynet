package com.amazon.aws.tray_app.source.task.web;

import com.amazon.aws.tray_app.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.task.dto.AssignedTaskChunk;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.io.CsvChunkStreamWriter;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.UUID;

/**
 * Exposes source-node task assignment, chunk download, and completion endpoints
 * used by remote workers.
 */
@RestController
@RequestMapping("/jobs/tasks")
public class TaskController {

    private static final Logger log = LoggerFactory.getLogger(TaskController.class);

    private final TaskAssignmentService taskAssignmentService;
    private final CsvChunkStreamWriter csvChunkStreamWriter;

    public TaskController(TaskAssignmentService taskAssignmentService,
                          CsvChunkStreamWriter csvChunkStreamWriter) {
        this.taskAssignmentService = taskAssignmentService;
        this.csvChunkStreamWriter = csvChunkStreamWriter;
    }

    @GetMapping("/poll")
    public ResponseEntity<TaskAssignmentResponse> pollTask(@RequestParam UUID workerId) {
        return taskAssignmentService.assignNextRemoteTask(workerId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping(value = "/{taskId}/chunk", produces = "text/csv")
    public ResponseEntity<StreamingResponseBody> downloadChunk(@PathVariable UUID taskId,
                                                               @RequestParam UUID workerId) {
        return taskAssignmentService.assignedTaskChunk(taskId, workerId)
                .map((AssignedTaskChunk assignment) -> {
                    StreamingResponseBody body = output -> {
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
                    return ResponseEntity.ok()
                            .contentType(MediaType.parseMediaType("text/csv"))
                            .contentLength(contentLength(assignment))
                            .body(body);
                })
                .orElseGet(() -> {
                    log.warn("Chunk request rejected for task {} from worker {}", shortId(taskId), shortId(workerId));
                    return ResponseEntity.notFound().build();
                });
    }

    @PostMapping("/{taskId}/complete")
    public ResponseEntity<Void> completeTask(@PathVariable UUID taskId,
                                             @RequestParam UUID workerId,
                                             @RequestBody QueryResult result) {
        if (!taskAssignmentService.recordTaskResult(taskId, workerId, result)) {
            log.warn("Completion rejected for task {} from worker {}", shortId(taskId), shortId(workerId));
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok().build();
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

    private long contentLength(AssignedTaskChunk assignment) {
        return rangeLength(assignment.headerBoundary()) + rangeLength(assignment.chunkBoundary());
    }

    private long rangeLength(ChunkBoundary boundary) {
        return boundary.endByte() - boundary.startByte();
    }

}
