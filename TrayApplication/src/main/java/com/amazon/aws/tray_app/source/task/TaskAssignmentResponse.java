package com.amazon.aws.tray_app.source.task;

import java.util.UUID;

public record TaskAssignmentResponse(
        UUID taskId,
        UUID jobId,
        long startByte,
        long endByte,
        String perChunkSql,
        String filePath
) {}
