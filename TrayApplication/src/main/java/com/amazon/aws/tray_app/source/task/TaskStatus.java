package com.amazon.aws.tray_app.source.task;

/**
 * Lifecycle state for a task as it moves through assignment and completion.
 */
public enum TaskStatus {
    PENDING, ASSIGNED, COMPLETED, FAILED
}
