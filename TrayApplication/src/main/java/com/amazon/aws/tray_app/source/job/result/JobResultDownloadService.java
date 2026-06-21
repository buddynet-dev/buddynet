package com.amazon.aws.tray_app.source.job.result;

import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.source.job.JobStatus;
import com.amazon.aws.tray_app.source.task.result.ResultMergeService;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/**
 * Prepares the merged result of the current completed job for CSV download.
 */
@Service
public class JobResultDownloadService {

    private final JobService jobService;
    private final ResultMergeService resultMergeService;

    public JobResultDownloadService(JobService jobService,
                                    ResultMergeService resultMergeService) {
        this.jobService = jobService;
        this.resultMergeService = resultMergeService;
    }

    public Optional<JobResultDownload> prepareDownload(UUID jobId) {
        Job job = jobService.activeJob();
        if (job == null || !job.jobId().equals(jobId)) {
            return Optional.empty();
        }

        if (job.status() != JobStatus.COMPLETED) {
            throw new IllegalStateException("Job result is not ready");
        }

        return resultMergeService.mergedResult()
                .map(artifact -> new JobResultDownload(
                        "job-" + jobId + "-result.csv",
                        artifact.path(),
                        artifact.sizeBytes()
                ));
    }
}
