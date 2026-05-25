package com.amazon.aws.tray_app.source.file;

import com.amazon.aws.tray_app.source.schema.CsvSchema;

import java.nio.file.Path;

/**
 * Uploaded CSV materialized on disk with the schema derived from its header.
 */
public record UploadedCsvFile(Path filePath, CsvSchema schema) {
}
