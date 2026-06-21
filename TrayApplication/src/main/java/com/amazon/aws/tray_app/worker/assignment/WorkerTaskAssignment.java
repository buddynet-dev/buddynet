package com.amazon.aws.tray_app.worker.assignment;

import com.amazon.aws.tray_app.source.task.dto.TaskExecutionPlan;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunkKey;

import java.nio.file.Path;
import java.util.UUID;

/**
 * Task assignment claimed by this worker, including the downloaded CSV chunk to execute.
 */
public record WorkerTaskAssignment(
        UUID taskId,
        UUID jobId,
        TaskExecutionPlan executionPlan,
        Path chunkFile,
        StagedChunkKey stagedChunkKey,
        boolean temporaryChunkFile
) {
}
