package com.amazon.aws.tray_app.source.task.result.exception;

import java.util.UUID;

/**
 * Signals that a result merge was interrupted because the owning job was canceled.
 *
 * <p>This exception distinguishes expected cancellation from a genuine merge
 * failure. Callers can catch it to stop completion flow quietly without marking
 * the job failed.</p>
 */

public class MergeCanceledException extends RuntimeException {

    public MergeCanceledException(UUID jobId) {
        super("Merge was canceled for job " + shortId(jobId));
    }

    public MergeCanceledException(UUID jobId, Throwable cause) {
        super("Merge was canceled for job " + shortId(jobId), cause);
    }

    private static String shortId(UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
    }

}
