package com.amazon.aws.tray_app.source.query.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * Represents the structure of a CSV file with column definitions.
 */
public record CsvSchema(List<ColumnDefinition> columns) {
    public boolean hasColumn(String columnName) {
        return columns.stream()
                .anyMatch(col -> col.name().equalsIgnoreCase(columnName));
    }
}