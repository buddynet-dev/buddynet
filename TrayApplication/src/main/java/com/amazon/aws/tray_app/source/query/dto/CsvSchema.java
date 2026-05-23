package com.amazon.aws.tray_app.source.query.dto;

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

    /**
     * Represents a single column in the CSV schema.
     */
    public static class ColumnDefinition {
        private String name;
        private String type; // DuckDB type: INTEGER, VARCHAR, DOUBLE, etc.

        public ColumnDefinition() {
        }

        public ColumnDefinition(String name, String type) {
            this.name = name;
            this.type = type;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getType() {
            return type;
        }

        public void setType(String type) {
            this.type = type;
        }
    }
}
