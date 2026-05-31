package com.amazon.aws.tray_app.worker;

import java.util.UUID;

public record WorkerStatus(
        boolean enabled,
        String state,
        UUID currentTaskId,
        String currentSourceNode,
        UUID lastCompletedTaskId,
        String lastError
) {
}
