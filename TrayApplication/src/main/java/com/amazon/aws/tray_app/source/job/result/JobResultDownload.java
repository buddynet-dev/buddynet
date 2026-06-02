package com.amazon.aws.tray_app.source.job.result;

/**
 * Download-ready CSV filename and bytes for a completed job result.
 */
public record JobResultDownload(String filename, byte[] content) {
}
