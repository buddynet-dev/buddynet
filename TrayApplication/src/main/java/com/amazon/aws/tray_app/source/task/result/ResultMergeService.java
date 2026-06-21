package com.amazon.aws.tray_app.source.task.result;

import com.amazon.aws.tray_app.arrow.ArrowMemory;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.worker.result.QueryResultArtifact;
import org.apache.arrow.c.ArrowArrayStream;
import org.apache.arrow.c.Data;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.ipc.ArrowStreamReader;
import org.duckdb.DuckDBConnection;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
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

    private static final Pattern SAFE_COLUMN_TYPE = Pattern.compile(
            "[A-Za-z][A-Za-z0-9_]*(?:\\s*\\(\\s*\\d+\\s*(?:,\\s*\\d+\\s*)?\\))?"
    );

    private final Set<UUID> completedTaskIds = new HashSet<>();
    private UUID activeJobId;
    private Connection partialResultsConnection;
    private boolean partialResultsTableCreated;
    private boolean mergeAttempted;
    private MergedResultArtifact mergedResult;

    public synchronized void start(UUID jobId) {
        completedTaskIds.clear();
        closePartialResultsConnection();
        deleteMergedResultArtifact();
        activeJobId = jobId;
        partialResultsTableCreated = false;
        mergeAttempted = false;
        mergedResult = null;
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

    public synchronized boolean addPartialResult(UUID jobId, UUID taskId, QueryResultArtifact artifact) {
        if (!jobId.equals(activeJobId)) {
            return false;
        }

        if (completedTaskIds.contains(taskId)) {
            return true;
        }

        validatePartialResultArtifact(artifact);

        try {
            importArrowPartialResult(taskId, artifact);
            completedTaskIds.add(taskId);
            return true;
        } catch (SQLException | IOException e) {
            throw new IllegalStateException(
                    "Failed to import Arrow task result: " + e.getMessage(),
                    e);
        }
    }

    public synchronized int partialResultCount() {
        return completedTaskIds.size();
    }

    public synchronized MergedResultArtifact merge(String combineSql) {
        if (mergeAttempted) {
            throw new IllegalStateException("Task results have already been merged");
        }
        mergeAttempted = true;

        if (!partialResultsTableCreated) {
            mergedResult = emptyMergedResultArtifact();
            return mergedResult;
        }

        Path outputPath = null;
        try (Statement statement = partialResultsConnection.createStatement()) {
            outputPath = Files.createTempFile("tray-merged-result-", ".csv");
            statement.execute(copyToCsvSql(combineSql, outputPath));
            mergedResult = new MergedResultArtifact(outputPath, Files.size(outputPath));
            return mergedResult;
        } catch (SQLException | IOException e) {
            deleteIfExists(outputPath);
            throw new IllegalStateException("Failed to merge task results: " + e.getMessage(), e);
        } finally {
            closePartialResultsConnection();
            partialResultsTableCreated = false;
        }
    }

    public synchronized Optional<MergedResultArtifact> mergedResult() {
        return Optional.ofNullable(mergedResult);
    }

    @Override
    public synchronized void destroy() {
        closePartialResultsConnection();
        deleteMergedResultArtifact();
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
        ensurePartialResultsConnection();

        if (!partialResultsTableCreated) {
            try (Statement statement = partialResultsConnection.createStatement()) {
                statement.execute(createPartialResultsTableSql(result));
                partialResultsTableCreated = true;
            }
        }
    }

    private void importArrowPartialResult(UUID taskId, QueryResultArtifact artifact)
            throws SQLException, IOException {
        DuckDBConnection connection = duckDbConnection();
        String streamName = arrowStreamName(taskId);

        try (RootAllocator allocator = ArrowMemory.rootAllocator();
             InputStream input = Files.newInputStream(artifact.path());
             ArrowStreamReader reader = new ArrowStreamReader(input, allocator);
             ArrowArrayStream arrowStream = ArrowArrayStream.allocateNew(allocator);
             Statement statement = connection.createStatement()) {
            Data.exportArrayStream(allocator, reader, arrowStream);
            connection.registerArrowStream(streamName, arrowStream);
            if (!partialResultsTableCreated) {
                statement.execute("CREATE TEMP TABLE partial_results AS SELECT * FROM "
                        + quoteIdentifier(streamName));
                partialResultsTableCreated = true;
            } else {
                statement.execute("INSERT INTO partial_results SELECT * FROM "
                        + quoteIdentifier(streamName));
            }
        }
    }

    private void validatePartialResultArtifact(QueryResultArtifact artifact) {
        if (artifact == null) {
            throw new IllegalArgumentException("Partial result artifact is missing");
        }
    }

    private DuckDBConnection duckDbConnection() throws SQLException {
        return (DuckDBConnection) ensurePartialResultsConnection();
    }

    private Connection ensurePartialResultsConnection() throws SQLException {
        if (partialResultsConnection == null || partialResultsConnection.isClosed()) {
            partialResultsConnection = DriverManager.getConnection("jdbc:duckdb:");
        }
        return partialResultsConnection;
    }

    private String arrowStreamName(UUID taskId) {
        String suffix = taskId == null
                ? UUID.randomUUID().toString()
                : taskId.toString();
        return "arrow_partial_" + suffix.replace("-", "_");
    }

    private MergedResultArtifact emptyMergedResultArtifact() {
        Path outputPath = null;
        try {
            outputPath = Files.createTempFile("tray-merged-result-", ".csv");
            return new MergedResultArtifact(outputPath, 0);
        } catch (IOException e) {
            deleteIfExists(outputPath);
            throw new IllegalStateException(
                    "Failed to create empty merged result: " + e.getMessage(),
                    e);
        }
    }

    private String copyToCsvSql(String combineSql, Path outputPath) {
        return "COPY (" + combineSql + ") TO '"
                + escapeSqlPath(outputPath)
                + "' (HEADER, DELIMITER ',')";
    }

    private String escapeSqlPath(Path path) {
        return path.toAbsolutePath().toString()
                .replace("\\", "/")
                .replace("'", "''");
    }

    private void deleteMergedResultArtifact() {
        if (mergedResult == null) {
            return;
        }
        deleteIfExists(mergedResult.path());
        mergedResult = null;
    }

    private void deleteIfExists(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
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
