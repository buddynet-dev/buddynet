package com.amazon.aws.trayapp.worker.execution;

import com.amazon.aws.trayapp.arrow.ArrowMemory;
import com.amazon.aws.trayapp.instrumentation.PhaseStats;
import com.amazon.aws.trayapp.instrumentation.TaskMetricsCollector;
import com.amazon.aws.trayapp.source.job.JobCanceledEvent;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import com.amazon.aws.trayapp.source.schema.DuckDbCsvSchemaFormatter;
import com.amazon.aws.trayapp.worker.result.QueryResult;
import com.amazon.aws.trayapp.worker.result.QueryResultArtifact;
import com.amazon.aws.trayapp.config.WorkerProperties;
import jakarta.annotation.PostConstruct;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.ipc.ArrowReader;
import org.apache.arrow.vector.ipc.ArrowStreamWriter;
import org.duckdb.DuckDBDriver;
import org.duckdb.DuckDBResultSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import java.util.UUID;

/**
 * Executes task SQL with DuckDB, one task at a time.
 *
 * <p>Local tasks share one reusable connection. Access is serialized because
 * every query replaces the same temporary {@code input_table} view. SQL that
 * arrived from another node runs on a sandboxed connection instead.</p>
 */
@Component
public class DuckDbTaskExecutor implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(DuckDbTaskExecutor.class);
    private final TaskMetricsCollector metricsCollector;
    private final int arrowBatchRows;
    private final Object connectionLock = new Object();
    private RootAllocator arrowAllocator;
    private Connection connection;
    private volatile Statement runningLocalStatement;

    @Autowired
    public DuckDbTaskExecutor(TaskMetricsCollector metricsCollector,
                              WorkerProperties workerProperties) {
        this(metricsCollector, workerProperties.getResults().getArrowBatchRows());
    }

    DuckDbTaskExecutor(TaskMetricsCollector metricsCollector, int arrowBatchRows) {
        this.metricsCollector = metricsCollector;
        if (arrowBatchRows <= 0) {
            throw new IllegalArgumentException("arrowBatchRows must be positive");
        }
        this.arrowBatchRows = arrowBatchRows;
    }

    @PostConstruct
    void initialize() {
        long start = System.nanoTime();
        synchronized (connectionLock) {
            try (Statement statement = connection().createStatement()) {
                statement.execute("SELECT 1");
            } catch (SQLException e) {
                throw new IllegalStateException("Failed to initialize DuckDB", e);
            }
        }
        log.info("DuckDB connection initialized in {}ms",
                (System.nanoTime() - start) / 1_000_000);
    }

    QueryResult executeJson(UUID taskId,
                            Path chunkFile,
                            CsvSchema schema,
                            String sql,
                            boolean local,
                            PhaseStats stats) {
        return execute(taskId, chunkFile, schema, sql, local, stats, (resultSet, queryStart) -> {
            QueryResult result = QueryResult.from(resultSet);
            recordPhase(taskId, stats, "duckdb-query", System.nanoTime() - queryStart, local);
            return result;
        });
    }

    QueryResultArtifact executeArrow(UUID taskId,
                                     Path chunkFile,
                                     CsvSchema schema,
                                     String sql,
                                     boolean local,
                                     PhaseStats stats) {
        return execute(taskId, chunkFile, schema, sql, local, stats, (resultSet, queryStart) -> {
            recordPhase(taskId, stats, "duckdb-query", System.nanoTime() - queryStart, local);
            long exportStart = System.nanoTime();
            QueryResultArtifact artifact = exportArrow(taskId, (DuckDBResultSet) resultSet);
            recordPhase(taskId, stats, "arrow-export", System.nanoTime() - exportStart, local);
            return artifact;
        });
    }

    /**
     * Interrupts the local query of a canceled job. A local job can be one long
     * query, which would otherwise keep running and block the next job.
     */
    @EventListener
    public void onJobCanceled(JobCanceledEvent event) {
        Statement statement = runningLocalStatement;
        if (statement == null) {
            return;
        }
        try {
            statement.cancel();
        } catch (SQLException e) {
            log.debug("Could not interrupt local query: {}", e.getMessage());
        }
    }

    private <T> T execute(UUID taskId,
                          Path chunkFile,
                          CsvSchema schema,
                          String sql,
                          boolean local,
                          PhaseStats stats,
                          ResultReader<T> reader) {
        synchronized (connectionLock) {
            try {
                long initStart = System.nanoTime();
                Connection duckDb = local ? connection() : openSandbox(chunkFile);
                try {
                    recordPhase(taskId, stats, "duckdb-init", System.nanoTime() - initStart, local);
                    return runTask(duckDb, taskId, chunkFile, schema, sql, local, stats, reader);
                } finally {
                    if (!local) {
                        duckDb.close();
                    }
                }
            } catch (SQLException | IOException e) {
                log.warn("Task SQL failed for chunk {}: {}", chunkFile, e.getMessage());
                throw new IllegalStateException("Task execution failed: " + e.getMessage(), e);
            }
        }
    }

    private <T> T runTask(Connection duckDb,
                          UUID taskId,
                          Path chunkFile,
                          CsvSchema schema,
                          String sql,
                          boolean local,
                          PhaseStats stats,
                          ResultReader<T> reader) throws SQLException, IOException {
        try (Statement statement = duckDb.createStatement()) {
            if (local) {
                runningLocalStatement = statement;
            }
            long viewStart = System.nanoTime();
            prepareInputTable(statement, chunkFile, schema);
            recordPhase(taskId, stats, "duckdb-view", System.nanoTime() - viewStart, local);

            long queryStart = System.nanoTime();
            try (ResultSet resultSet = statement.executeQuery(sql)) {
                return reader.read(resultSet, queryStart);
            }
        } finally {
            if (local) {
                runningLocalStatement = null;
            }
        }
    }

    private void prepareInputTable(Statement statement,
                                   Path chunkFile,
                                   CsvSchema schema) throws SQLException {
        statement.execute("CREATE OR REPLACE TEMP VIEW input_table AS SELECT * FROM read_csv('"
                + escapeSqlPath(chunkFile)
                + "', "
                + DuckDbCsvSchemaFormatter.readCsvOptions(schema)
                + ")");
    }

    private QueryResultArtifact exportArrow(UUID taskId,
                                            DuckDBResultSet resultSet) throws SQLException, IOException {
        Path artifactPath = Files.createTempFile(
                "tray-result-" + taskId.toString().substring(0, 8) + "-",
                ".arrow");
        try {
            writeArrowStream(resultSet, artifactPath);
            return new QueryResultArtifact(artifactPath, Files.size(artifactPath));
        } catch (SQLException | IOException | RuntimeException e) {
            deleteIncompleteArtifact(artifactPath);
            throw e;
        }
    }

    private void writeArrowStream(DuckDBResultSet resultSet,
                                  Path artifactPath) throws SQLException, IOException {
        try (ArrowReader reader =
                     (ArrowReader) resultSet.arrowExportStream(arrowAllocator(), arrowBatchRows);
             OutputStream output = Files.newOutputStream(artifactPath);
             ArrowStreamWriter writer = new ArrowStreamWriter(
                     reader.getVectorSchemaRoot(),
                     null,
                     output)) {
            writer.start();
            while (reader.loadNextBatch()) {
                writer.writeBatch();
            }
            writer.end();
        }
    }

    private void deleteIncompleteArtifact(Path artifactPath) {
        try {
            Files.deleteIfExists(artifactPath);
        } catch (IOException cleanupError) {
            log.warn("Failed to delete incomplete Arrow result {}: {}",
                    artifactPath, cleanupError.getMessage());
        }
    }

    private Connection connection() throws SQLException {
        if (connection == null || connection.isClosed()) {
            connection = open();
        }
        return connection;
    }

    /**
     * Opens a throwaway connection for SQL written by another node. It can read
     * the task's input file and nothing else: no other files, no network, no
     * extensions, and no way to lift those limits.
     */
    private Connection openSandbox(Path chunkFile) throws SQLException {
        Connection sandbox = open();
        try (Statement statement = sandbox.createStatement()) {
            statement.execute("SET allowed_paths=['" + escapeSqlPath(chunkFile) + "']");
            statement.execute("SET temp_directory=''");
            statement.execute("SET enable_external_access=false");
            statement.execute("SET lock_configuration=true");
            return sandbox;
        } catch (SQLException e) {
            sandbox.close();
            throw e;
        }
    }

    private Connection open() throws SQLException {
        Properties properties = new Properties();
        properties.setProperty(DuckDBDriver.JDBC_STREAM_RESULTS, "true");
        return DriverManager.getConnection("jdbc:duckdb:", properties);
    }

    private RootAllocator arrowAllocator() {
        if (arrowAllocator == null) {
            arrowAllocator = ArrowMemory.rootAllocator();
        }
        return arrowAllocator;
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

    @Override
    public void destroy() {
        synchronized (connectionLock) {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException e) {
                    log.warn("Failed to close DuckDB connection: {}", e.getMessage());
                } finally {
                    connection = null;
                }
            }
            if (arrowAllocator != null) {
                arrowAllocator.close();
                arrowAllocator = null;
            }
        }
    }

    @FunctionalInterface
    private interface ResultReader<T> {
        T read(ResultSet resultSet, long queryStart) throws SQLException, IOException;
    }
}
