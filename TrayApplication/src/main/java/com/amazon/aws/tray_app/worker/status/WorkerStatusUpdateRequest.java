package com.amazon.aws.tray_app.worker.status;

/**
 * Request body used by the status endpoint to enable or disable worker mode.
 */
public record WorkerStatusUpdateRequest(boolean enabled) {
}
