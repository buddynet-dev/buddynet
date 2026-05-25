package com.amazon.aws.tray_app.source.schema;

/**
 * Represents a single column in the CSV schema.
 */
public class ColumnDefinition {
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
