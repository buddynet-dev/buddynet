package com.amazon.aws.tray_app.source.model;

import java.util.UUID;

public record Task(
    UUID taskId,
    Chunk chunk,
    String perChunkSql,
    TaskStatus status,
    UUID assignedWorkerId
) {}
