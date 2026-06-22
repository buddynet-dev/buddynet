package com.amazon.aws.tray_app.source.job;

import java.util.UUID;

/**
 * Signals that a source job was canceled by the local user.
 */
public record JobCanceledEvent(UUID jobId) {
}
