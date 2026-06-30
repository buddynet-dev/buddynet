package com.amazon.aws.tray_app.worker.result;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Tabular SQL result data shared between worker execution and source-side merge.
 */
public record QueryResult(
        List<String> columns,
        List<String> columnTypes,
        List<List<Object>> rows
) implements TaskResult {

    public static QueryResult from(ResultSet resultSet) throws SQLException {
        ResultSetMetaData metadata = resultSet.getMetaData();
        int columnCount = metadata.getColumnCount();
        List<String> columns = new ArrayList<>();
        List<String> columnTypes = new ArrayList<>();
        for (int i = 1; i <= columnCount; i++) {
            columns.add(metadata.getColumnLabel(i));
            columnTypes.add(metadata.getColumnTypeName(i));
        }

        List<List<Object>> rows = new ArrayList<>();
        while (resultSet.next()) {
            List<Object> row = new ArrayList<>();
            for (int i = 1; i <= columnCount; i++) {
                row.add(resultSet.getObject(i));
            }
            rows.add(row);
        }

        return new QueryResult(columns, columnTypes, rows);
    }
}
