package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.source.job.Job;

import java.util.Optional;
import java.util.UUID;

interface TaskCompletionContext {

    boolean isActiveJob(UUID jobId);

    Optional<Job> markMergeSubmittedIfComplete(UUID jobId, int partialResultCount);

    void markActiveJobFailed(UUID jobId, String reason, RuntimeException e);
}
