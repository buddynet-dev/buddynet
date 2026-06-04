package com.amazon.aws.tray_app.source.job;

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
