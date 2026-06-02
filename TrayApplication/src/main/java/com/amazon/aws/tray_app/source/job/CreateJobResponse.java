package com.amazon.aws.tray_app.source.job;

import java.util.UUID;

/**
 * Response returned after a source job is accepted and task assignment starts.
 */
public record CreateJobResponse(UUID jobId) {}
