package com.amazon.aws.tray_app.source.chunking.preparation;

/**
 * Lifecycle of one prechunk generation.
 */
public enum PreparedCsvPreparationStatus {
    PLANNING,
    PREPARING,
    COMPLETED,
    FAILED
}
