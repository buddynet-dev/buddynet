package com.amazon.aws.tray_app.source.file;

import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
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

            return new CsvSchema(columns);
        } catch (SQLException e) {
            if (isFileLocked(e)) {
                throw new IllegalArgumentException(
                        "CSV file is open in another application. Close it in Excel and select it again.", e);
            }

            throw new IllegalArgumentException("Failed to derive CSV schema: " + e.getMessage(), e);
        }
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
