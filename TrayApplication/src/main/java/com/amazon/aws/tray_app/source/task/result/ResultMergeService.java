package com.amazon.aws.tray_app.source.task.result;

import com.amazon.aws.tray_app.arrow.ArrowMemory;
import com.amazon.aws.tray_app.source.task.result.exception.MergeCanceledException;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.worker.result.QueryResultArtifact;
import org.apache.arrow.c.ArrowArrayStream;
import org.apache.arrow.c.Data;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.ipc.ArrowStreamReader;
import org.duckdb.DuckDBConnection;
import org.springframework.beans.factory.DisposableBean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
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
    private Statement activeMergeStatement;
    private UUID activeMergeJobId;
    private boolean partialResultsTableCreated;
    private boolean mergeAttempted;
    private QueryResult mergedResult;

    /**
     * Starts a new partial result store for the provided job.
     * @param jobId id of the job that owns all subsequently recorded partial results
     */
    public synchronized void start(UUID jobId) {
        completedTaskIds.clear();
        closePartialResultsConnection();
        activeJobId = jobId;
        partialResultsTableCreated = false;
        mergeAttempted = false;
        mergedResult = null;
    }

    /**
     * Cancels the active partial-result store when it belongs to the given job.
     *
     * <p>If a merge is currently running, this method clears the ownership state while holding the lock and then requests cancellation
     * of the active JDBC statement outside the lock. The merge thread remains responsible for the actual closing of the connection.</p>
     * @param jobId id of the job being cancelled
     * @return true iff the currently active job is the same as the job to get cancelled and it is reset
     */
    public boolean cancel(UUID jobId) {
        Statement statementToCancel;
        Connection connectionToClose;
        int partialResultCount;
        boolean hadTable;
        boolean hadMergedResult;

        synchronized (this) {
            if (!jobId.equals(activeJobId)) {
                log.info("Skipping partial result store reset for canceled job {}; active store belongs to {}",
                        shortId(jobId), shortId(activeJobId));
                return false;
            }

            partialResultCount = completedTaskIds.size();
            hadTable = partialResultsTableCreated;
            hadMergedResult = mergedResult != null;
            statementToCancel = activeMergeStatement;
            connectionToClose = activeMergeStatement == null ? partialResultsConnection : null;

            completedTaskIds.clear();
            partialResultsConnection = null;
            activeJobId = null;
            activeMergeStatement = null;
            activeMergeJobId = null;
            partialResultsTableCreated = false;
            mergeAttempted = false;
            mergedResult = null;
        }

        cancelMergeStatement(statementToCancel, jobId);
        closeConnection(connectionToClose);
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

    /**
     * Executes the job's combine SQL against the accumulated partial-results table.
     *
     * <p>The method registers the active merge under the lock, leaves it while executing the SQL query so that a cancellation can
     * interrupt it, and then acquires the lock again and checks that ownership did not change before publishing the merged result.</p>
     *
     * @param combineSql the SQL query used to merge all {@code partial_results}
     * @return the result set as a Java object: {@code QueryResult}
     */
    public QueryResult merge(String combineSql) {
        MergeContext merge = beginMerge();
        if (merge.emptyResult() != null) {
            return merge.emptyResult();
        }

        QueryResult result;
        try (Statement statement = merge.statement();
             ResultSet resultSet = statement.executeQuery(combineSql)) {
            result = QueryResult.from(resultSet);
        } catch (SQLException e) {
            if (isMergeCanceled(merge.jobId())) {
                throw new MergeCanceledException(merge.jobId(), e);
            }
            throw new IllegalStateException("Failed to merge task results: " + e.getMessage(), e);
        } finally {
            finishMerge(merge);
        }

        synchronized (this) {
            if(!merge.jobId().equals(activeJobId)) {
                throw new MergeCanceledException(merge.jobId());
            }
            mergedResult = result;
            return mergedResult;
        }

    }

    /**
     * @return the merged QueryResult object, if it currently exists.
     */
    public synchronized Optional<QueryResult> mergedResult() {
        return Optional.ofNullable(mergedResult);
    }

    /**
     * Releases any open partial-result resources owned by this service.
     */
    @Override
    public void destroy() {
        Statement statementToCancel;
        UUID mergeJobId;
        Connection connectionToClose;
        synchronized (this) {
            statementToCancel = activeMergeStatement;
            mergeJobId = activeMergeJobId;
            connectionToClose = activeMergeStatement == null ? partialResultsConnection : null;

            activeMergeStatement = null;
            activeMergeJobId = null;
            partialResultsConnection = null;
            activeJobId = null;
        }

        cancelMergeStatement(statementToCancel, mergeJobId);
        closeConnection(connectionToClose);
    }

    /**
     * Marks a merge attempt as started and creates the context necessary for a merge.
     * @return the MergeContext instance containing the active job id, merge connection, statement to execute,
     * and an empty QueryResult instance in case there are no partial results to merge.
     * @throws IllegalStateException if no active job owns the partial result store, task results were already merged,
     * or a statement cannot be created.
     */
    private synchronized MergeContext beginMerge() {
        if (activeJobId == null) {
            throw new IllegalStateException("No active job owns the partial result store");
        }

        if (mergeAttempted) {
            throw new IllegalStateException("Task results have already been merged");
        }
        mergeAttempted = true;

        UUID jobId = activeJobId;
        if (!partialResultsTableCreated) {
            mergedResult = new QueryResult(List.of(), List.of(), List.of());
            return new MergeContext(jobId, null, null, mergedResult);
        }

        try {
            Statement statement = partialResultsConnection.createStatement();
            activeMergeStatement = statement;
            activeMergeJobId = jobId;
            return new MergeContext(jobId, partialResultsConnection, statement, null);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to prepare task result merge: " + e.getMessage(), e);
        }
    }

    /**
     *
     * @param jobId id of the job that might have gotten cancelled
     * @return true if the active job is not equivalent to the jobId provided, false otherwise.
     */
    private synchronized boolean isMergeCanceled(UUID jobId) {
        return !jobId.equals(activeJobId);
    }

    /**
     * Clears active merge information and closes the connection after SQL execution is finished.
     * @param merge the context of the current merge
     */
    private void finishMerge(MergeContext merge) {
        synchronized (this) {
            if (activeMergeStatement == merge.statement()) {
                activeMergeStatement = null;
                activeMergeJobId = null;
            }

            if (merge.jobId().equals(activeJobId)) {
                partialResultsConnection = null;
                partialResultsTableCreated = false;
            }
        }
        closeConnection(merge.connection());
    }

    /**
     * Validates that a partial result can be inserted into the partial_results table.
     * @param result partial task to validate
     */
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

    private void validatePartialResultArtifact(QueryResultArtifact artifact) {
        if (artifact == null) {
            throw new IllegalArgumentException("Partial result artifact is missing");
        }
    }

    /**
     * Creates the DuckDB connection and temporary partial-results table when needed.
     *
     * @param result first result whose column shape defines the table
     * @throws SQLException if DuckDB connection or table creation fails
     */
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

    /**
     * Builds the DDL used to create the temporary {@code partial_results} table.
     * @param result result whose column names and types define the table
     * @return CREATE TABLE SQL for the partial-results table
     */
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

    /**
     * Detaches and closes the current partial-results connection, if present.
     */
    private void closePartialResultsConnection() {
        if (partialResultsConnection == null) {
            return;
        }

        Connection connection = partialResultsConnection;
        partialResultsConnection = null;
        closeConnection(connection);
    }

    /**
     * Closes a JDBC connection, ignoring close failures.
     * @param connection connection to close. may be null.
     */
    private void closeConnection(Connection connection) {
        if (connection == null) {
            return;
        }

        try {
            connection.close();
        } catch (SQLException ignored) {
        }
    }

    /**
     * Requests cancellation of an active merge statement.
     * @param statement the statement to cancel. may be null.
     * @param jobId the job id (used for logging)
     */
    private void cancelMergeStatement(Statement statement, UUID jobId) {
        if (statement == null) {
            return;
        }

        try {
            statement.cancel();
            log.info("Requested cancellation of active merge for job {}", shortId(jobId));
        } catch (SQLException e) {
            log.debug("Failed to cancel active merge for job {}: {}", shortId(jobId), e.getMessage());
        }
    }

}
