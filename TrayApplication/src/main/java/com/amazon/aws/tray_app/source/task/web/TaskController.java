package com.amazon.aws.tray_app.source.task.web;

import com.amazon.aws.tray_app.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.Optional;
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
    private final ClaimedTaskChunkResponseFactory chunkResponseFactory;

    public TaskController(TaskAssignmentService taskAssignmentService,
                          ClaimedTaskChunkResponseFactory chunkResponseFactory) {
        this.taskAssignmentService = taskAssignmentService;
        this.chunkResponseFactory = chunkResponseFactory;
    }

    @GetMapping(value = "/claim-chunk", produces = "text/csv")
    public ResponseEntity<StreamingResponseBody> claimAndDownloadChunk(
            @RequestParam UUID workerId,
            @RequestHeader(value = "Accept-Encoding", required = false) String acceptEncoding) {
        Optional<TaskAssignmentResponse> task = taskAssignmentService.assignNextRemoteTask(workerId);
        if (task.isEmpty()) {
            return ResponseEntity.noContent().build();
        }

        UUID taskId = task.get().taskId();
        return taskAssignmentService.assignedTaskChunk(taskId, workerId)
                .map(assignment -> chunkResponseFactory.ok(task.get(), workerId, assignment, acceptEncoding))
                .orElseGet(() -> {
                    log.warn("Claimed task {} for worker {} but chunk could not be resolved",
                            shortId(taskId), shortId(workerId));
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

    @PostMapping("/{taskId}/release")
    public ResponseEntity<Void> releaseTask(@PathVariable UUID taskId,
                                           @RequestParam UUID workerId) {
        if (!taskAssignmentService.releaseTask(taskId, workerId)) {
            log.warn("Release rejected for task {} from worker {}", shortId(taskId), shortId(workerId));
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok().build();
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

}
