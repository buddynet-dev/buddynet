package com.amazon.aws.tray_app.worker.result;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * File-backed Arrow IPC result produced by a worker task.
 *
 * <p>The component that accepts ownership of the artifact must close it after
 * upload, import, rejection, or failure.</p>
 */
public record QueryResultArtifact(Path path, long sizeBytes)
        implements TaskResult, AutoCloseable {

    public QueryResultArtifact {
        Objects.requireNonNull(path, "path");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
    }

    @Override
    public void close() throws IOException {
        Files.deleteIfExists(path);
    }
}
