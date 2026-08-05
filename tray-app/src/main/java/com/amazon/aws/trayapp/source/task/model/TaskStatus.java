package com.amazon.aws.trayapp.source.task.model;

/**
 * Lifecycle state for a task as it moves through assignment and completion.
 */
public enum TaskStatus {
    PENDING, ASSIGNED, COMPLETED, FAILED
}
