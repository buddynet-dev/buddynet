package com.amazon.aws.tray_app.source.job;

import java.util.UUID;

/**
 * Signals that a source job has finished its user-visible lifecycle.
 */
public record JobCompletedEvent(UUID jobId) {
}
