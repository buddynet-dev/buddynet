package com.amazon.aws.tray_app.worker.execution;

import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.source.job.JobCanceledEvent;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.schema.DuckDbCsvSchemaFormatter;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

/**
 * Owns the worker's reusable DuckDB connection and executes SQL against one
 * materialized CSV chunk at a time.
 *
 * <p>The connection is shared by local and remote task execution. Access is
 * serialized because every query replaces the same temporary {@code input_table}
 * view before running its per-chunk SQL.</p>
 */
@Component
public class DuckDbTaskExecutor implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(DuckDbTaskExecutor.class);

    private final TaskMetricsCollector metricsCollector;
    private final Object connectionLock = new Object();
    private volatile Connection connection;
    private volatile Statement activeStatement;

    public DuckDbTaskExecutor(TaskMetricsCollector metricsCollector) {
        this.metricsCollector = metricsCollector;
    }

    QueryResult execute(UUID taskId,
                        Path chunkFile,
                        CsvSchema schema,
                        String sql,
                        boolean local,
                        PhaseStats stats) {
        long initStart = System.nanoTime();
        synchronized (connectionLock) {
            try {
                Connection duckDb = connection();
                try (Statement statement = duckDb.createStatement()) {
                    activeStatement = statement;
                    recordPhase(taskId, stats, "duckdb-init", System.nanoTime() - initStart, local);

                    long viewStart = System.nanoTime();
                    statement.execute("CREATE OR REPLACE TEMP VIEW input_table AS SELECT * FROM read_csv('"
                            + escapeSqlPath(chunkFile)
                            + "', HEADER=true, AUTO_DETECT=false, columns="
                            + DuckDbCsvSchemaFormatter.columnsMap(schema)
                            + ")");
                    recordPhase(taskId, stats, "duckdb-view", System.nanoTime() - viewStart, local);

                    long queryStart = System.nanoTime();
                    try (ResultSet resultSet = statement.executeQuery(sql)) {
                        QueryResult result = QueryResult.from(resultSet);
                        recordPhase(taskId, stats, "duckdb-query", System.nanoTime() - queryStart, local);
                        return result;
                    }
                } finally {
                    activeStatement = null;
                }
            } catch (SQLException e) {
                log.warn("Task SQL failed for chunk {}: {}", chunkFile, e.getMessage());
                throw new IllegalStateException("Task execution failed: " + e.getMessage(), e);
            }
        }
    }

    private Connection connection() throws SQLException {
        if (connection == null || connection.isClosed()) {
            connection = DriverManager.getConnection("jdbc:duckdb:");
        }
        return connection;
    }

    private void recordPhase(UUID taskId,
                             PhaseStats stats,
                             String phase,
                             long nanos,
                             boolean local) {
        metricsCollector.recordTaskPhase(taskId, phase, nanos, local);
        if (stats != null) {
            stats.recordPhase(phase, nanos);
        }
    }

    private String escapeSqlPath(Path path) {
        return path.toAbsolutePath().toString()
                .replace("\\", "/")
                .replace("'", "''");
    }

    @EventListener
    public void onJobCanceled(JobCanceledEvent event) {
        log.info("Closing active DuckDB task execution resources for canceled job {}",
                shortId(event.jobId()));
        closeActiveExecution();
    }

    @Override
    public void destroy() {
        closeConnection();
    }

    private void closeActiveExecution() {
        Statement statement = activeStatement;
        if (statement != null) {
            try {
                statement.close();
            } catch (SQLException e) {
                log.debug("Failed to close active DuckDB statement: {}", e.getMessage());
            }
        }

        Connection duckDb = connection;
        if (duckDb != null) {
            try {
                duckDb.close();
            } catch (SQLException e) {
                log.debug("Failed to close active DuckDB connection: {}", e.getMessage());
            } finally {
                connection = null;
            }
        }
    }

    private void closeConnection() {
        synchronized (connectionLock) {
            if (connection == null) {
                return;
            }

            try {
                connection.close();
            } catch (SQLException e) {
                log.warn("Failed to close DuckDB connection: {}", e.getMessage());
            } finally {
                connection = null;
            }
        }
    }

    private String shortId(UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
    }
}
