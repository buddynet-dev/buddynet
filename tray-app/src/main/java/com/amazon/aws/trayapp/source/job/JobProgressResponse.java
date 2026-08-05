package com.amazon.aws.trayapp.source.job;

import java.util.UUID;

/**
 * Frontend-facing progress counts for the current distributed job.
 */
public record JobProgressResponse(
        UUID jobId,
        JobStatus status,
        int totalTasks,
        long pending,
        long assigned,
        long completed,
        long failed
) {
}
