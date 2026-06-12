package com.amazon.aws.tray_app.source.job;

import com.amazon.aws.tray_app.source.job.result.JobResultDownloadService;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.unit.DataSize;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Exposes job creation, progress polling, and completed result download endpoints.
 */
@RestController
@RequestMapping("/jobs")
public class JobController {

    private final JobService jobService;
    private final JobResultDownloadService jobResultDownloadService;
    private final long defaultChunkSizeBytes;

    public JobController(JobService jobService,
                         JobResultDownloadService jobResultDownloadService,
                         @Value("${source.chunk-size:256MB}") DataSize defaultChunkSize) {
        this.jobService = jobService;
        this.jobResultDownloadService = jobResultDownloadService;
        this.defaultChunkSizeBytes = defaultChunkSize.toBytes();
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public CreateJobResponse createJob(
            @RequestParam("fileId") UUID fileId,
            @RequestParam("pipeline") String pipeline,
            @RequestParam(value = "chunkSizeBytes", required = false) Long chunkSizeBytes) {
        long resolvedChunkSize = chunkSizeBytes != null ? chunkSizeBytes : defaultChunkSizeBytes;
        Job job = jobService.createJob(fileId, pipeline, resolvedChunkSize);
        return new CreateJobResponse(job.jobId());
    }

    @GetMapping("/{jobId}")
    public ResponseEntity<JobProgressResponse> getJobProgress(@PathVariable UUID jobId) {
        return jobService.progress(jobId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/{jobId}/cancel")
    public ResponseEntity<Void> cancelJob(@PathVariable UUID jobId) {
        return jobService.cancelJob(jobId)
                ? ResponseEntity.noContent().build()
                : ResponseEntity.notFound().build();
    }

    @GetMapping(value = "/{jobId}/result", produces = "text/csv")
    public ResponseEntity<byte[]> downloadResult(@PathVariable UUID jobId) {
        return jobResultDownloadService.prepareDownload(jobId)
                .map(download -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .header(HttpHeaders.CONTENT_DISPOSITION,
                                "attachment; filename=\"" + download.filename() + "\"")
                        .body(download.content()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ErrorResponse> handleActiveJobConflict(IllegalStateException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponse(exception.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleInvalidJobRequest(IllegalArgumentException exception) {
        return ResponseEntity.badRequest()
                .body(new ErrorResponse(exception.getMessage()));
    }

    private record ErrorResponse(String message) {
    }
}
