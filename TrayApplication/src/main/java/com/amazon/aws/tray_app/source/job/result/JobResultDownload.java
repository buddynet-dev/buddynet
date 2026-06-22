package com.amazon.aws.tray_app.source.job.result;

import java.nio.file.Path;

/**
 * Download-ready CSV filename and file metadata for a completed job result.
 */
public record JobResultDownload(String filename, Path path, long sizeBytes) {
}
