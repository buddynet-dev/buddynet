package com.amazon.aws.tray_app.worker.result;

/**
 * Result payload accepted by the source-side asynchronous recorder.
 */
public sealed interface TaskResult permits QueryResult, QueryResultArtifact {
}
