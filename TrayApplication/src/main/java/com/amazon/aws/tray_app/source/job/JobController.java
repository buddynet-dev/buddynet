package com.amazon.aws.tray_app.source.job;

import com.amazon.aws.tray_app.source.job.result.JobResultDownloadService;

import org.springframework.core.io.FileSystemResource;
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

    public JobController(JobService jobService,
                         JobResultDownloadService jobResultDownloadService) {
        this.jobService = jobService;
        this.jobResultDownloadService = jobResultDownloadService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public CreateJobResponse createJob(
            @RequestParam("fileId") UUID fileId,
            @RequestParam("pipeline") String pipeline) {
        Job job = jobService.createJob(fileId, pipeline);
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
    public ResponseEntity<FileSystemResource> downloadResult(@PathVariable UUID jobId) {
        return jobResultDownloadService.prepareDownload(jobId)
                .map(download -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .contentLength(download.sizeBytes())
                        .header(HttpHeaders.CONTENT_DISPOSITION,
                                "attachment; filename=\"" + download.filename() + "\"")
                        .body(new FileSystemResource(download.path())))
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
