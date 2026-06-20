package com.amazon.aws.tray_app.utils.io;

/**
 * Copy timings produced while writing one CSV task chunk.
 *
 * <p>The header and payload are tracked separately because both source-node
 * local execution and remote streaming reuse the same header for every task.
 * Keeping these timings in the I/O layer lets callers report benchmark phases
 * without duplicating the range-copy implementation.</p>
 */
public record CsvChunkWriteStats(long headerCopyNanos, long payloadCopyNanos) {
}
