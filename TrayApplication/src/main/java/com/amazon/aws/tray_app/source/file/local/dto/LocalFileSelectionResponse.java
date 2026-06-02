package com.amazon.aws.tray_app.source.file.local.dto;

import com.amazon.aws.tray_app.source.file.local.RegisteredLocalFile;
import com.amazon.aws.tray_app.source.schema.CsvSchema;

import java.util.UUID;

/**
 * Frontend-safe metadata for a selected local file, intentionally excluding
 * the absolute filesystem path.
 */
public record LocalFileSelectionResponse(
        UUID fileId,
        String fileName,
        long sizeBytes,
        CsvSchema schema
) {
    public static LocalFileSelectionResponse from(RegisteredLocalFile file) {
        return new LocalFileSelectionResponse(
                file.fileId(),
                file.fileName(),
                file.sizeBytes(),
                file.schema()
        );
    }
}
