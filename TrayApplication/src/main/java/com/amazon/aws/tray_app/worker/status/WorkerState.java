package com.amazon.aws.tray_app.worker.status;

/**
 * Worker loop lifecycle values exposed through the worker status endpoint.
 */
public enum WorkerState {
    IDLE,
    RUNNING,
    ERROR
}
