package com.amazon.aws.trayapp.source.schema;

/**
 * Represents a single column in the CSV schema.
 */
public record ColumnDefinition(String name, String type) {
}
