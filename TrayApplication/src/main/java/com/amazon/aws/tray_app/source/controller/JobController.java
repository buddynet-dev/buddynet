package com.amazon.aws.tray_app.source.controller;

import com.amazon.aws.tray_app.source.model.CreateJobResponse;
import com.amazon.aws.tray_app.source.model.Job;
import com.amazon.aws.tray_app.source.service.JobService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/jobs")
public class JobController {

    private final JobService jobService;

    public JobController(JobService jobService) {
        this.jobService = jobService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public CreateJobResponse createJob(
            @RequestPart("file") MultipartFile csvFile,
            @RequestPart("pipeline") String pipeline,
            @RequestParam("chunkSizeBytes") long chunkSizeBytes) {
        Job job = jobService.createJob(csvFile, pipeline, chunkSizeBytes);
        return new CreateJobResponse(job.jobId());
    }
}
