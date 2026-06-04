package com.amazon.aws.tray_app.source.query.validation;

/**
 * Internal helpers for comparing SQL identifiers across parser and schema
 * representations.
 */
final class SqlIdentifierUtils {

    private SqlIdentifierUtils() {
    }

    static String normalizeColumnName(String columnName) {
        if (columnName.startsWith("\"") && columnName.endsWith("\"")) {
            return columnName.substring(1, columnName.length() - 1);
        }
        return columnName;
    }
}
