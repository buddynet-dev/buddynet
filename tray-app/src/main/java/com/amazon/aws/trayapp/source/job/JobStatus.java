package com.amazon.aws.trayapp.source.job;

/**
 * Lifecycle state of a source job from creation through merge or failure.
 */
public enum JobStatus {
    RUNNING, COMPLETED, FAILED, CANCELED
}
