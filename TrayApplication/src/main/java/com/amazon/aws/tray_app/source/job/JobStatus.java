package com.amazon.aws.tray_app.source.job;

/**
 * Lifecycle state of a source job from creation through merge or failure.
 */
public enum JobStatus {
    RUNNING, COMPLETED, FAILED, CANCELED
}
