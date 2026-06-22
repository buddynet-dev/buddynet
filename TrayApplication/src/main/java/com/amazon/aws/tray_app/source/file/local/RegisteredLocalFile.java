package com.amazon.aws.tray_app.source.file.local;

import com.amazon.aws.tray_app.source.schema.CsvSchema;

import java.nio.file.Path;
import java.util.UUID;

/**
 * Backend-only record for a CSV selected on the source-node machine.
 */
public record RegisteredLocalFile(
        UUID fileId,
        Path path,
        String fileName,
        long sizeBytes,
        long lastModifiedMillis,
        CsvSchema schema
) {
}
