package com.amazon.aws.tray_app.source.schema;

import java.util.ArrayList;
import java.util.List;

/**
 * Represents the structure of a CSV file with column definitions.
 */
public class CsvSchema {
    private List<ColumnDefinition> columns;

    public CsvSchema() {
        this.columns = new ArrayList<>();
    }

    public CsvSchema(List<ColumnDefinition> columns) {
        this.columns = columns;
    }

    public List<ColumnDefinition> getColumns() {
        return columns;
    }

    public void setColumns(List<ColumnDefinition> columns) {
        this.columns = columns;
    }

    public boolean hasColumn(String columnName) {
        return columns.stream()
                .anyMatch(col -> col.getName().equalsIgnoreCase(columnName));
    }
}
