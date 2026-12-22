package com.amazon.aws.trayapp.source.schema;

import java.util.List;

/**
 * Represents the structure of a CSV file: its columns and its formatting.
 */
public record CsvSchema(List<ColumnDefinition> columns, CsvDialect dialect) {

    public CsvSchema(List<ColumnDefinition> columns) {
        this(columns, CsvDialect.DEFAULT);
    }

    public boolean hasColumn(String columnName) {
        return columns.stream()
                .anyMatch(col -> col.name().equalsIgnoreCase(columnName));
    }
}
