package com.amazon.aws.trayapp.source.job;

import java.util.UUID;

/**
 * Signals that a source job reached a terminal failed state.
 */
public record JobFailedEvent(UUID jobId) {
}
