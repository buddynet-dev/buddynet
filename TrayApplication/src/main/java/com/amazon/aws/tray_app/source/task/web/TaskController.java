package com.amazon.aws.tray_app.source.task.web;

import com.amazon.aws.tray_app.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.tray_app.source.chunking.staging.StagingAssignmentService;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkResponseFactory;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.worker.assignment.WorkerWorkHeaders;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.worker.result.QueryResultArtifact;
import com.amazon.aws.tray_app.worker.result.ResultMediaTypes;
import com.amazon.aws.tray_app.source.task.result.ResultSpoolService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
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
import java.io.IOException;
import java.io.UncheckedIOException;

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
    private final StagingAssignmentService stagingAssignmentService;
    private final StagingChunkResponseFactory stagingResponseFactory;
    private final JobService jobService;
    private final ResultSpoolService resultSpoolService;

    public TaskController(TaskAssignmentService taskAssignmentService,
                          ClaimedTaskChunkResponseFactory chunkResponseFactory,
                          StagingAssignmentService stagingAssignmentService,
                          StagingChunkResponseFactory stagingResponseFactory,
                          JobService jobService,
                          ResultSpoolService resultSpoolService) {
        this.taskAssignmentService = taskAssignmentService;
        this.chunkResponseFactory = chunkResponseFactory;
        this.stagingAssignmentService = stagingAssignmentService;
        this.stagingResponseFactory = stagingResponseFactory;
        this.jobService = jobService;
        this.resultSpoolService = resultSpoolService;
    }

    @GetMapping(value = "/claim-chunk", produces = "text/csv")
    public ResponseEntity<StreamingResponseBody> claimAndDownloadChunk(
            @RequestParam UUID workerId,
            @RequestHeader HttpHeaders headers,
            @RequestHeader(value = "Accept-Encoding", required = false) String acceptEncoding) {
        boolean acceptsStaging = WorkerWorkHeaders.acceptsStaging(headers);
        stagingAssignmentService.recordWorkerPoll(workerId, acceptsStaging);
        if (WorkerWorkHeaders.resetsStagedChunks(headers)) {
            stagingAssignmentService.evictAll(workerId);
        }
        WorkerWorkHeaders.optionalChunkId(headers, WorkerWorkHeaders.CACHED_CHUNK)
                .ifPresent(chunkId ->
                        stagingAssignmentService.acknowledge(workerId, chunkId));
        WorkerWorkHeaders.optionalChunkId(headers, WorkerWorkHeaders.EVICTED_CHUNK)
                .ifPresent(chunkId ->
                        stagingAssignmentService.evict(workerId, chunkId));
        WorkerWorkHeaders.bundleIds(headers, WorkerWorkHeaders.EVICTED_BUNDLE)
                .forEach(bundleId ->
                        stagingAssignmentService.evictBundle(workerId, bundleId));

        Optional<TaskAssignmentResponse> task = taskAssignmentService.assignNextRemoteTask(workerId);
        if (task.isPresent()) {
            UUID taskId = task.get().taskId();
            boolean cached = stagingAssignmentService.isCachedBy(
                    workerId,
                    task.get().stagingChunkId());
            return taskAssignmentService.assignedTaskChunk(taskId, workerId)
                    .map(assignment -> chunkResponseFactory.ok(
                            task.get(),
                            workerId,
                            assignment,
                            acceptEncoding,
                            !cached,
                            () -> taskAssignmentService.releaseTask(taskId, workerId)))
                    .orElseGet(() -> {
                        taskAssignmentService.releaseTask(taskId, workerId);
                        log.warn("Claimed task {} for worker {} but chunk could not be resolved",
                                shortId(taskId), shortId(workerId));
                        return ResponseEntity.notFound().build();
                    });
        }

        if (!jobService.hasRunningJob() && acceptsStaging) {
            var staged = stagingAssignmentService.reserveNext(
                    workerId,
                    WorkerWorkHeaders.maxStagingChunkBytes(headers));
            if (staged.isPresent()) {
                return stagingResponseFactory.ok(
                        staged.get(),
                        workerId,
                        acceptEncoding,
                        () -> stagingAssignmentService.release(
                                workerId,
                                staged.get().id()));
            }
        }

        if (jobService.hasRunningJob()
                || stagingAssignmentService.hasWorkerVisibleWork()) {
            return ResponseEntity.accepted()
                    .header(WorkerWorkHeaders.RETRY_AFTER_MILLIS, "250")
                    .build();
        }
        return ResponseEntity.noContent()
                .header(
                        WorkerWorkHeaders.SOURCE_AVAILABLE,
                        Boolean.FALSE.toString())
                .build();
    }

    @PostMapping(
            value = "/{taskId}/complete",
            consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> completeTask(@PathVariable UUID taskId,
                                             @RequestParam UUID workerId,
                                             @RequestBody QueryResult result) {
        if (!taskAssignmentService.recordTaskResult(taskId, workerId, result)) {
            log.warn("Completion rejected for task {} from worker {}", shortId(taskId), shortId(workerId));
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok().build();
    }

    @PostMapping(
            value = "/{taskId}/complete",
            consumes = ResultMediaTypes.ARROW_IPC_STREAM_VALUE)
    public ResponseEntity<Void> completeArrowTask(
            @PathVariable UUID taskId,
            @RequestParam UUID workerId,
            HttpServletRequest request) {
        QueryResultArtifact artifact;
        try {
            artifact = resultSpoolService.spool(request.getInputStream());
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to spool Arrow task result", e);
        }

        boolean accepted;
        try {
            accepted = taskAssignmentService.recordTaskArtifact(
                    taskId,
                    workerId,
                    artifact);
        } catch (RuntimeException e) {
            closeRejectedArtifact(artifact);
            throw e;
        }

        if (!accepted) {
            closeRejectedArtifact(artifact);
            log.warn("Arrow completion rejected for task {} from worker {}",
                    shortId(taskId), shortId(workerId));
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok().build();
    }

    private void closeRejectedArtifact(QueryResultArtifact artifact) {
        try {
            artifact.close();
        } catch (IOException e) {
            log.warn("Failed to delete rejected Arrow artifact {}: {}",
                    artifact.path(), e.getMessage());
        }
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
