package com.amazon.aws.tray_app.source.job;

import java.util.UUID;

/**
 * Signals that a source job reached a terminal failed state.
 */
public record JobFailedEvent(UUID jobId) {
}
