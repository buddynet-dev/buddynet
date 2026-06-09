package com.amazon.aws.tray_app.worker.assignment;

public enum TaskReleaseOutcome {
    RELEASED,
    RETRYABLE_FAILURE,
    REJECTED
}
