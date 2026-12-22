package com.amazon.aws.trayapp.source.job;

import java.util.UUID;

/**
 * Frontend-facing progress counts for the current job.
 *
 * @param error     why the job failed, or null when it has not failed
 * @param localOnly whether the job runs on this machine without using other nodes
 */
public record JobProgressResponse(
        UUID jobId,
        JobStatus status,
        int totalTasks,
        long pending,
        long assigned,
        long completed,
        long failed,
        String error,
        boolean localOnly
) {
}
