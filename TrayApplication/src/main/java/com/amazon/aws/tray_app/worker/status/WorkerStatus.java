package com.amazon.aws.tray_app.worker.status;

import java.util.UUID;

/**
 * Snapshot exposed to the UI for the worker loop's current mode and activity.
 */
public record WorkerStatus(
        boolean enabled,
        WorkerState state,
        UUID currentTaskId,
        String currentSourceNode,
        UUID lastCompletedTaskId,
        String lastError
) {
}
