package com.amazon.aws.trayapp.source.schema;

/**
 * CSV formatting detected once from the whole source file.
 *
 * <p>Every chunk is read with this dialect instead of being sniffed on its own.
 * A chunk whose sampled dates are all ambiguous (05/03/2024) could otherwise be
 * read with day and month swapped.</p>
 *
 * @param dateFormat      DuckDB format string, or null for ISO dates
 * @param timestampFormat DuckDB format string, or null for ISO timestamps
 */
public record CsvDialect(
        String delimiter,
        String quote,
        String escape,
        String dateFormat,
        String timestampFormat
) {
    public static final CsvDialect DEFAULT = new CsvDialect(",", "\"", "\"", null, null);
}
