package com.amazon.aws.tray_app.source.task.result;

import java.nio.file.Path;
import java.util.Objects;

/**
 * File-backed final result produced by the source-side merge query.
 */
public record MergedResultArtifact(Path path, long sizeBytes) {

    public MergedResultArtifact {
        Objects.requireNonNull(path, "path");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
    }
}
