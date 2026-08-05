package com.amazon.aws.trayapp.source.task.dto;

import com.amazon.aws.trayapp.source.chunking.staging.StagingChunkId;

import java.util.UUID;

/**
 * Remote-worker assignment response returned from the source node after a
 * successful task poll.
 */
public record TaskAssignmentResponse(
        UUID taskId,
        UUID jobId,
        TaskExecutionPlan executionPlan,
        StagingChunkId stagingChunkId
) {}
