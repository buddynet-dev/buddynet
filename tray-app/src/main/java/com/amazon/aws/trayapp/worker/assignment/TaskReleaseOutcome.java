package com.amazon.aws.trayapp.worker.assignment;

public enum TaskReleaseOutcome {
    RELEASED,
    RETRYABLE_FAILURE,
    REJECTED
}
