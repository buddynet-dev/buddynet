package com.amazon.aws.tray_app.worker.assignment;

import com.amazon.aws.tray_app.worker.staging.model.StagedChunk;

/**
 * Result of one direct work request to a source node.
 */
public sealed interface RemoteWorkResult {

    record Staged(StagedChunk chunk) implements RemoteWorkResult {
    }

    record Execution(WorkerTaskAssignment task) implements RemoteWorkResult {
    }

    record RetryAfter(long delayMillis) implements RemoteWorkResult {
        public RetryAfter {
            if (delayMillis < 0) {
                throw new IllegalArgumentException("delayMillis must not be negative");
            }
        }
    }

    record NoWork() implements RemoteWorkResult {
    }

    record SourceUnavailable() implements RemoteWorkResult {
    }
}
