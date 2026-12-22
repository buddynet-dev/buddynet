package com.amazon.aws.trayapp.source.file;

import com.amazon.aws.trayapp.source.schema.ColumnDefinition;
import com.amazon.aws.trayapp.source.schema.CsvDialect;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Derives a CSV schema from a selected file so jobs and workers agree on
 * column names and DuckDB column types.
 */
@Service
public class CsvSchemaService {

    public CsvSchema deriveSchema(Path filePath) {
        if (!Files.isReadable(filePath)) {
            throw new IllegalArgumentException("CSV file is not readable: " + filePath);
        }
        if (isEmptyFile(filePath)) {
            throw new IllegalArgumentException("CSV file has no columns");
        }

        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:");
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(schemaProbeSql(filePath))) {
            ResultSetMetaData metadata = resultSet.getMetaData();
            List<ColumnDefinition> columns = new ArrayList<>();
            for (int column = 1; column <= metadata.getColumnCount(); column++) {
                columns.add(new ColumnDefinition(
                        metadata.getColumnName(column),
                        metadata.getColumnTypeName(column)));
            }

            if (columns.isEmpty()) {
                throw new IllegalArgumentException("CSV file has no columns");
            }

            return new CsvSchema(columns, detectDialect(connection, filePath));
        } catch (SQLException e) {
            if (isFileLocked(e)) {
                throw new IllegalArgumentException(
                        "CSV file is open in another application. Close it in Excel and select it again.", e);
            }

            throw new IllegalArgumentException("Failed to derive CSV schema: " + e.getMessage(), e);
        }
    }

    private CsvDialect detectDialect(Connection connection, Path filePath) throws SQLException {
        String sql = "SELECT Delimiter, Quote, Escape, DateFormat, TimestampFormat FROM sniff_csv('"
                + escapeSqlPath(filePath) + "', HEADER=true)";
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            if (!resultSet.next()) {
                return CsvDialect.DEFAULT;
            }
            // DuckDB reports "(empty)" when the sample contains no quotes. Later rows
            // still might, so fall back to the standard double quote.
            String quote = detectedOr(resultSet.getString(2), CsvDialect.DEFAULT.quote());
            return new CsvDialect(
                    detectedOr(resultSet.getString(1), CsvDialect.DEFAULT.delimiter()),
                    quote,
                    detectedOr(resultSet.getString(3), quote),
                    detectedOr(resultSet.getString(4), null),
                    detectedOr(resultSet.getString(5), null));
        }
    }

    private String detectedOr(String detected, String fallback) {
        return detected == null || detected.isEmpty() || detected.equals("(empty)")
                ? fallback
                : detected;
    }

    private boolean isFileLocked(SQLException e) {
        String message = e.getMessage();
        return message != null && message.contains("File is already open");
    }

    private boolean isEmptyFile(Path filePath) {
        try {
            return Files.size(filePath) == 0;
        } catch (IOException e) {
            throw new IllegalArgumentException("CSV file is not readable: " + filePath, e);
        }
    }

    private String schemaProbeSql(Path filePath) {
        return "SELECT * FROM read_csv_auto('" + escapeSqlPath(filePath) + "', HEADER=true) LIMIT 0";
    }

    private String escapeSqlPath(Path path) {
        return path.toAbsolutePath().toString()
                .replace("\\", "/")
                .replace("'", "''");
    }
}
