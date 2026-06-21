package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.schema.DuckDbCsvSchemaFormatter;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.statement.select.PlainSelect;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Estimates grouped result size by sampling source rows with DuckDB.
 */
@Service
public class GroupCardinalityEstimator {

    private static final int SAMPLE_SEED = 42;

    public GroupCardinalityEstimate estimate(Path sourceFile,
                                             CsvSchema schema,
                                             PlainSelect query,
                                             int sampleRows) {
        if (sourceFile == null || schema == null || query == null
                || query.getGroupBy() == null || sampleRows <= 0) {
            return GroupCardinalityEstimate.unknown();
        }

        List<Expression> groupExpressions = groupExpressions(query);
        if (groupExpressions.isEmpty()) {
            return GroupCardinalityEstimate.unknown();
        }

        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:");
             Statement statement = connection.createStatement()) {
            statement.execute(inputTableSql(sourceFile, schema));
            try (ResultSet resultSet = statement.executeQuery(
                    estimateSql(query, groupExpressions, sampleRows))) {
                if (!resultSet.next()) {
                    return GroupCardinalityEstimate.unknown();
                }
                return GroupCardinalityEstimate.certain(
                        resultSet.getLong("sample_rows"),
                        resultSet.getLong("sample_groups"));
            }
        } catch (SQLException e) {
            return GroupCardinalityEstimate.unknown();
        }
    }

    private List<Expression> groupExpressions(PlainSelect query) {
        if (query.getGroupBy().getGroupByExpressionList() == null) {
            return List.of();
        }

        List<?> expressions = query.getGroupBy()
                .getGroupByExpressionList()
                .getExpressions();

        return expressions.stream()
                .map(Expression.class::cast)
                .toList();
    }

    private String inputTableSql(Path sourceFile, CsvSchema schema) {
        return "CREATE OR REPLACE TEMP VIEW input_table AS SELECT * FROM read_csv('"
                + escapeSqlPath(sourceFile)
                + "', HEADER=true, AUTO_DETECT=false, columns="
                + DuckDbCsvSchemaFormatter.columnsMap(schema)
                + ")";
    }

    private String estimateSql(PlainSelect query,
                               List<Expression> groupExpressions,
                               int sampleRows) {
        String groupBy = groupExpressions.stream()
                .map(Expression::toString)
                .collect(Collectors.joining(", "));
        String where = query.getWhere() == null
                ? ""
                : " WHERE " + query.getWhere();
        return """
                WITH filtered AS (
                    SELECT *
                    FROM input_table
                    %s
                ),
                sample AS (
                    SELECT *
                    FROM filtered
                    USING SAMPLE reservoir(%d ROWS)
                    REPEATABLE (%d)
                ),
                groups AS (
                    SELECT %s
                    FROM sample
                    GROUP BY %s
                )
                SELECT
                    (SELECT COUNT(*) FROM sample) AS sample_rows,
                    (SELECT COUNT(*) FROM groups) AS sample_groups
                """.formatted(where, sampleRows, SAMPLE_SEED, groupBy, groupBy);
    }

    private String escapeSqlPath(Path path) {
        return path.toAbsolutePath().toString()
                .replace("\\", "/")
                .replace("'", "''");
    }
}
