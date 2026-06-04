package com.amazon.aws.tray_app.source.job.result;

import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.source.job.JobStatus;
import com.amazon.aws.tray_app.source.task.result.ResultMergeService;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

/**
 * Prepares the merged result of the current completed job for CSV download.
 */
@Service
public class JobResultDownloadService {

    private final JobService jobService;
    private final ResultMergeService resultMergeService;
    private final QueryResultCsvSerializer csvSerializer;

    public JobResultDownloadService(JobService jobService,
                                    ResultMergeService resultMergeService,
                                    QueryResultCsvSerializer csvSerializer) {
        this.jobService = jobService;
        this.resultMergeService = resultMergeService;
        this.csvSerializer = csvSerializer;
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
                .map(result -> new JobResultDownload(
                        "job-" + jobId + "-result.csv",
                        csvSerializer.serialize(result).getBytes(StandardCharsets.UTF_8)
                ));
    }
}
