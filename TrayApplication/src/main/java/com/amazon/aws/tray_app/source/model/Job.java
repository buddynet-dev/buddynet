package com.amazon.aws.tray_app.source.model;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

public record Job(
    UUID jobId,
    Path filePath,
    String combineSql,
    JobStatus status,
    List<Task> tasks
) {}
