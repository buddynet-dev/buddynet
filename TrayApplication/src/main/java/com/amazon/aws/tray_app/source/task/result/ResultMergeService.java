package com.amazon.aws.tray_app.source.task.result;

import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.springframework.beans.factory.DisposableBean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Stores completed task results and merges them with the job's combine SQL.
 */
@Service
public class ResultMergeService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ResultMergeService.class);

    private static final Pattern SAFE_COLUMN_TYPE = Pattern.compile(
            "[A-Za-z][A-Za-z0-9_]*(?:\\s*\\(\\s*\\d+\\s*(?:,\\s*\\d+\\s*)?\\))?"
    );

    private final Set<UUID> completedTaskIds = new HashSet<>();
    private UUID activeJobId;
    private Connection partialResultsConnection;
    private boolean partialResultsTableCreated;
    private boolean mergeAttempted;
    private QueryResult mergedResult;

    public synchronized void start(UUID jobId) {
        completedTaskIds.clear();
        closePartialResultsConnection();
        activeJobId = jobId;
        partialResultsTableCreated = false;
        mergeAttempted = false;
        mergedResult = null;
    }

    public synchronized boolean cancel(UUID jobId) {
        if (!jobId.equals(activeJobId)) {
            log.info("Skipping partial result store reset for canceled job {}; active store belongs to {}",
                    shortId(jobId), shortId(activeJobId));
            return false;
        }

        int partialResultCount = completedTaskIds.size();
        boolean hadTable = partialResultsTableCreated;
        boolean hadMergedResult = mergedResult != null;
        completedTaskIds.clear();
        closePartialResultsConnection();
        activeJobId = null;
        partialResultsTableCreated = false;
        mergeAttempted = false;
        mergedResult = null;
        log.info("Reset partial result store for canceled job {}; partialResults={}, hadTable={}, hadMergedResult={}",
                shortId(jobId), partialResultCount, hadTable, hadMergedResult);
        return true;
    }

    /**
     * Stores a result only when it belongs to the job that owns the current
     * partial-results store.
     *
     * <p>The job check and insertion intentionally share this method's monitor
     * with {@link #start(UUID)}. A result that passed an earlier active-job
     * check cannot therefore be inserted after another job has reset the
     * store.</p>
     *
     * @return {@code true} when the result belongs to the active store,
     * including an already-recorded task; {@code false} for a stale job
     */
    public synchronized boolean addPartialResult(UUID jobId, UUID taskId, QueryResult result) {
        if (!jobId.equals(activeJobId)) {
            return false;
        }

        if (completedTaskIds.contains(taskId)) {
            return true;
        }

        validatePartialResultShape(result);

        try {
            ensurePartialResultsTable(result);
            insertPartialResult(result);
            completedTaskIds.add(taskId);
            return true;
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
        activeJobId = null;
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

        try (PreparedStatement statement =
                     partialResultsConnection.prepareStatement(insertSql(result.columns().size()))) {
            for (List<Object> row : result.rows()) {
                for (int i = 0; i < row.size(); i++) {
                    statement.setObject(i + 1, parameterValue(row.get(i)));
                }
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private Object parameterValue(Object value) {
        if (value instanceof BigInteger bigInteger) {
            return new BigDecimal(bigInteger);
        }
        if (value instanceof BigDecimal decimal && decimal.scale() < 0) {
            return decimal.setScale(0);
        }

        return value;
    }

    private String insertSql(int columnCount) {
        StringBuilder sql = new StringBuilder("INSERT INTO partial_results VALUES (");
        for (int i = 0; i < columnCount; i++) {
            if (i > 0) {
                sql.append(", ");
            }
            sql.append("?");
        }
        sql.append(")");
        return sql.toString();
    }

    private String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    private String shortId(UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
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
