package com.amazon.aws.trayapp.worker.result;

/**
 * Result payload accepted by the source-side asynchronous recorder.
 */
public sealed interface TaskResult permits QueryResult, QueryResultArtifact {
}
