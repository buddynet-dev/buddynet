package com.amazon.aws.trayapp.source.job.result;

import java.nio.file.Path;

/**
 * Download-ready CSV filename and file metadata for a completed job result.
 */
public record JobResultDownload(String filename, Path path, long sizeBytes) {
}
