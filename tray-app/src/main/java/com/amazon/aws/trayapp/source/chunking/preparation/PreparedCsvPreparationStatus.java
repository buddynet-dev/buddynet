package com.amazon.aws.trayapp.source.chunking.preparation;

/**
 * Lifecycle of one prechunk generation.
 */
public enum PreparedCsvPreparationStatus {
    PLANNING,
    PREPARING,
    COMPLETED,
    FAILED
}
