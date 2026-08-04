package com.amazon.aws.trayapp.worker.status;

/**
 * Worker loop lifecycle values exposed through the worker status endpoint.
 */
public enum WorkerState {
    IDLE,
    RUNNING,
    ERROR
}
