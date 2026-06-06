package com.amazon.aws.tray_app.source.task.result;

import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.duckdb.DuckDBAppender;
import org.duckdb.DuckDBConnection;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Stores completed task results and merges them with the job's combine SQL.
 */
@Service
public class ResultMergeService implements DisposableBean {

    private static final Pattern SAFE_COLUMN_TYPE = Pattern.compile(
            "[A-Za-z][A-Za-z0-9_]*(?:\\s*\\(\\s*\\d+\\s*(?:,\\s*\\d+\\s*)?\\))?"
    );

    private final Set<UUID> completedTaskIds = new HashSet<>();
    private Connection partialResultsConnection;
    private boolean partialResultsTableCreated;
    private boolean mergeAttempted;
    private QueryResult mergedResult;

    public synchronized void start() {
        completedTaskIds.clear();
        closePartialResultsConnection();
        partialResultsTableCreated = false;
        mergeAttempted = false;
        mergedResult = null;
    }

    public synchronized void addPartialResult(UUID taskId, QueryResult result) {
        if (completedTaskIds.contains(taskId)) {
            return;
        }

        validatePartialResultShape(result);

        try {
            ensurePartialResultsTable(result);
            insertPartialResult(result);
            completedTaskIds.add(taskId);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to store task result: " + e.getMessage(), e);
        }
    }

    public synchronized int partialResultCount() {
        return completedTaskIds.size();
    }

    public synchronized QueryResult merge(String combineSql) {
        if (mergeAttempted) {
            throw new IllegalStateException("Task results have already been merged");
        }
        mergeAttempted = true;

        if (!partialResultsTableCreated) {
            mergedResult = new QueryResult(List.of(), List.of(), List.of());
            return mergedResult;
        }

        try (Statement statement = partialResultsConnection.createStatement()) {
            try (ResultSet resultSet = statement.executeQuery(combineSql)) {
                mergedResult = QueryResult.from(resultSet);
                return mergedResult;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to merge task results: " + e.getMessage(), e);
        } finally {
            closePartialResultsConnection();
            partialResultsTableCreated = false;
        }
    }

    public synchronized Optional<QueryResult> mergedResult() {
        return Optional.ofNullable(mergedResult);
    }

    @Override
    public synchronized void destroy() {
        closePartialResultsConnection();
    }

    private void validatePartialResultShape(QueryResult result) {
        if (result == null) {
            throw new IllegalArgumentException("Partial result is missing");
        }

        if (result.columns() == null || result.columns().isEmpty()) {
            throw new IllegalArgumentException("Partial result must contain at least one column");
        }

        if (result.columnTypes() == null || result.columnTypes().size() != result.columns().size()) {
            throw new IllegalArgumentException("Partial result column type count must match column count");
        }

        if (result.rows() == null) {
            throw new IllegalArgumentException("Partial result rows are missing");
        }

        for (List<Object> row : result.rows()) {
            if (row == null || row.size() != result.columns().size()) {
                throw new IllegalArgumentException("Partial result row value count must match column count");
            }
        }
    }

    private void ensurePartialResultsTable(QueryResult result) throws SQLException {
        if (partialResultsConnection == null || partialResultsConnection.isClosed()) {
            partialResultsConnection = DriverManager.getConnection("jdbc:duckdb:");
        }

        if (!partialResultsTableCreated) {
            try (Statement statement = partialResultsConnection.createStatement()) {
                statement.execute(createPartialResultsTableSql(result));
                partialResultsTableCreated = true;
            }
        }
    }

    private String createPartialResultsTableSql(QueryResult result) {
        StringBuilder sql = new StringBuilder("CREATE TEMP TABLE partial_results (");
        for (int i = 0; i < result.columns().size(); i++) {
            if (i > 0) {
                sql.append(", ");
            }
            sql.append(quoteIdentifier(result.columns().get(i)))
                    .append(" ")
                    .append(columnTypeDdl(result.columnTypes().get(i)));
        }
        sql.append(")");
        return sql.toString();
    }

    private String columnTypeDdl(String columnType) {
        if (columnType == null || !SAFE_COLUMN_TYPE.matcher(columnType).matches()) {
            throw new IllegalArgumentException("Unsupported partial result column type: " + columnType);
        }

        return columnType;
    }

    private void insertPartialResult(QueryResult result) throws SQLException {
        if (result.rows().isEmpty()) {
            return;
        }

        DuckDBConnection duckDbConnection = partialResultsConnection.unwrap(DuckDBConnection.class);
        try (DuckDBAppender appender = duckDbConnection.createAppender(
                DuckDBConnection.DEFAULT_SCHEMA, "partial_results")) {
            for (List<Object> row : result.rows()) {
                appender.beginRow();
                for (int i = 0; i < row.size(); i++) {
                    appendValue(appender, result.columnTypes().get(i), row.get(i));
                }
                appender.endRow();
            }
            appender.flush();
        }
    }

    private void appendValue(DuckDBAppender appender, String columnType, Object value) throws SQLException {
        if (value == null) {
            appender.append((String) null);
            return;
        }

        String normalizedType = baseType(columnType);
        switch (normalizedType) {
            case "BOOLEAN", "BOOL" -> appendBoolean(appender, value);
            case "TINYINT", "UTINYINT", "SMALLINT", "USMALLINT" -> appender.append(asNumber(value).shortValue());
            case "INTEGER", "INT", "INT4", "UINTEGER" -> appender.append(asNumber(value).intValue());
            case "BIGINT", "INT8", "UBIGINT" -> appender.append(asNumber(value).longValue());
            case "HUGEINT", "UHUGEINT", "DECIMAL", "NUMERIC" -> appender.appendBigDecimal(asBigDecimal(value));
            case "FLOAT", "REAL" -> appender.append(asNumber(value).floatValue());
            case "DOUBLE" -> appender.append(asNumber(value).doubleValue());
            case "TIMESTAMP", "DATETIME" -> appender.appendLocalDateTime(asLocalDateTime(value));
            default -> appender.append(String.valueOf(value));
        }
    }

    private Number asNumber(Object value) {
        if (value instanceof Number number) {
            return number;
        }
        return new BigDecimal(String.valueOf(value));
    }

    private BigDecimal asBigDecimal(Object value) {
        BigDecimal decimal;
        if (value instanceof BigDecimal bigDecimal) {
            decimal = bigDecimal;
        } else if (value instanceof BigInteger bigInteger) {
            decimal = new BigDecimal(bigInteger);
        } else if (value instanceof Number number) {
            decimal = BigDecimal.valueOf(number.doubleValue());
        } else {
            decimal = new BigDecimal(String.valueOf(value));
        }

        return decimal.scale() < 0 ? decimal.setScale(0) : decimal;
    }

    private void appendBoolean(DuckDBAppender appender, Object value) throws SQLException {
        if (value instanceof Boolean bool) {
            appender.append(bool);
            return;
        }
        appender.append(Boolean.parseBoolean(String.valueOf(value)));
    }

    private LocalDateTime asLocalDateTime(Object value) {
        if (value instanceof LocalDateTime localDateTime) {
            return localDateTime;
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime();
        }
        return LocalDateTime.parse(String.valueOf(value));
    }

    private String baseType(String columnType) {
        String normalized = columnType.toUpperCase(Locale.ROOT).trim();
        int paren = normalized.indexOf('(');
        if (paren >= 0) {
            normalized = normalized.substring(0, paren).trim();
        }
        return normalized;
    }

    private String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    private void closePartialResultsConnection() {
        if (partialResultsConnection == null) {
            return;
        }

        try {
            partialResultsConnection.close();
        } catch (SQLException ignored) {
        } finally {
            partialResultsConnection = null;
        }
    }
}
