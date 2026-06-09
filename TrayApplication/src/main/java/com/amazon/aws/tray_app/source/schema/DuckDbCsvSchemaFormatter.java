package com.amazon.aws.tray_app.source.schema;

/**
 * Formats an explicitly detected CSV schema for DuckDB's {@code read_csv}
 * {@code columns} argument.
 */
public final class DuckDbCsvSchemaFormatter {

    private DuckDbCsvSchemaFormatter() {
    }

    public static String columnsMap(CsvSchema schema) {
        StringBuilder columns = new StringBuilder("{");
        for (int i = 0; i < schema.columns().size(); i++) {
            ColumnDefinition column = schema.columns().get(i);
            if (i > 0) {
                columns.append(", ");
            }
            columns.append("'")
                    .append(escapeSqlString(column.name()))
                    .append("': '")
                    .append(escapeSqlString(column.type()))
                    .append("'");
        }
        return columns.append("}").toString();
    }

    private static String escapeSqlString(String value) {
        return value.replace("'", "''");
    }
}
