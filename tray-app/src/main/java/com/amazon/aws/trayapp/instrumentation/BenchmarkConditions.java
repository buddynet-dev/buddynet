package com.amazon.aws.trayapp.instrumentation;

import java.nio.file.Path;

/**
 * Conditions under which a job ran, captured on the source node when the job
 * completes and logged with its timings.
 */
public record BenchmarkConditions(
        Path filePath,
        long fileSizeBytes,
        long chunkSizeBytes,
        int totalTasks,
        int localTasks,
        int remoteTasks,
        String queryExcerpt
) {
    public String summary() {
        String fileName = filePath != null ? filePath.getFileName().toString() : "unknown";
        String fileSize = humanBytes(fileSizeBytes);
        String chunkSize = humanBytes(chunkSizeBytes);
        return "file=" + fileName + " (" + fileSize + ")"
                + " | chunks=" + totalTasks
                + " | chunkSize=" + chunkSize
                + " | local=" + localTasks + "/" + totalTasks
                + " | remote=" + remoteTasks + "/" + totalTasks
                + " | query=\"" + queryExcerpt + "\"";
    }

    private static String humanBytes(long bytes) {
        if (bytes < 1024) return bytes + "B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + "KB";
        if (bytes < 1024L * 1024 * 1024) return (bytes / (1024 * 1024)) + "MB";
        return String.format("%.1fGB", bytes / (1024.0 * 1024 * 1024));
    }
}
