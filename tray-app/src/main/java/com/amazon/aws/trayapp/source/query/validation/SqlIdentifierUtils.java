package com.amazon.aws.trayapp.source.query.validation;

/**
 * Helpers for comparing and writing SQL identifiers across parser and schema
 * representations.
 */
public final class SqlIdentifierUtils {

    private SqlIdentifierUtils() {
    }

    public static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    public static String unquote(String identifier) {
        if (identifier.length() >= 2 && identifier.startsWith("\"") && identifier.endsWith("\"")) {
            return identifier.substring(1, identifier.length() - 1).replace("\"\"", "\"");
        }
        return identifier;
    }
}
