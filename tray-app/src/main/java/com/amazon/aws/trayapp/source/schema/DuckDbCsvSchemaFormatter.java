package com.amazon.aws.trayapp.source.schema;

/**
 * Formats an explicitly detected CSV schema as DuckDB {@code read_csv} options.
 */
public final class DuckDbCsvSchemaFormatter {

    private DuckDbCsvSchemaFormatter() {
    }

    /**
     * Formats every {@code read_csv} option needed to read a file, or a chunk of
     * it, exactly as it was detected.
     */
    public static String readCsvOptions(CsvSchema schema) {
        CsvDialect dialect = schema.dialect();
        StringBuilder options = new StringBuilder("HEADER=true, AUTO_DETECT=false");
        appendOption(options, "delim", dialect.delimiter());
        appendOption(options, "quote", dialect.quote());
        appendOption(options, "escape", dialect.escape());
        appendOption(options, "dateformat", dialect.dateFormat());
        appendOption(options, "timestampformat", dialect.timestampFormat());
        return options.append(", columns=").append(columnsMap(schema)).toString();
    }

    private static void appendOption(StringBuilder options, String name, String value) {
        if (value != null) {
            options.append(", ").append(name).append("='")
                    .append(escapeSqlString(value)).append("'");
        }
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
