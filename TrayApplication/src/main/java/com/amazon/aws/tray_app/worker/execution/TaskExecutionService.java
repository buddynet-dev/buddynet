package com.amazon.aws.tray_app.worker.execution;

import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.source.job.JobCompletedEvent;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.worker.assignment.WorkerTaskAssignment;
import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.dto.LocalTaskAssignment;
import org.springframework.beans.factory.DisposableBean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Executes a claimed task's CSV chunk with DuckDB.
 *
 * <p>When benchmarking is enabled, this records the three DuckDB sub-phases per task at
 * DEBUG via the injected {@link TaskMetricsCollector}: {@code duckdb-init} (connection
 * open), {@code duckdb-view} (CSV view creation), {@code duckdb-query} (query execution +
 * result materialization). This reveals where time goes inside a task — cold-start
 * overhead vs. actual query work.</p>
 */
@Service
public class TaskExecutionService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(TaskExecutionService.class);
    private static final int CHUNK_COPY_BUFFER_BYTES = 1024 * 1024;

    private final TaskMetricsCollector metricsCollector;
    private final Object duckDbLock = new Object();
    private final Queue<Path> deferredLocalTempFiles = new ConcurrentLinkedQueue<>();
    private final ExecutorService tempCleanupExecutor = Executors.newSingleThreadExecutor(
            namedThreadFactory("local-temp-cleanup"));
    private Connection duckDbConnection;

    public TaskExecutionService(TaskMetricsCollector metricsCollector) {
        this.metricsCollector = metricsCollector;
    }

    public QueryResult executeLocal(LocalTaskAssignment task) {
        return executeLocal(task, null);
    }

    public QueryResult executeLocal(LocalTaskAssignment task, PhaseStats stats) {
        long copyStart = System.nanoTime();
        Path chunkFile = createLocalChunkFile(task, stats);
        recordPhase(task.taskId(), stats, "local-chunk-copy", System.nanoTime() - copyStart, true);

        try {
            return executeSql(task.taskId(), chunkFile, task.schema(), task.perChunkSql(), true, stats);
        } finally {
            deferredLocalTempFiles.add(chunkFile);
        }
    }

    public QueryResult executeRemote(WorkerTaskAssignment task, PhaseStats stats) {
        return executeSql(task.taskId(), task.chunkFile(), task.schema(), task.perChunkSql(), false, stats);
    }

    public void cleanupRemoteTaskFile(WorkerTaskAssignment task) {
        tempCleanupExecutor.execute(() -> {
            long started = System.nanoTime();
            deleteTempFile(task.chunkFile());
            log.info("Deleted remote task chunk file for task {} after report in {}ms",
                    shortId(task.taskId()), (System.nanoTime() - started) / 1_000_000);
        });
    }

    private Path createLocalChunkFile(LocalTaskAssignment task, PhaseStats stats) {
        if (!Files.isReadable(task.sourceFile())) {
            throw new IllegalStateException("Task file is not readable: " + task.sourceFile());
        }

        try {
            long tempCreateStart = System.nanoTime();
            Path chunkFile = Files.createTempFile("tray-task-", ".csv");
            recordPhase(task.taskId(), stats, "local-temp-create", System.nanoTime() - tempCreateStart, true);

            try (FileChannel source = FileChannel.open(task.sourceFile(), StandardOpenOption.READ);
                 FileChannel output = FileChannel.open(chunkFile, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.allocateDirect(CHUNK_COPY_BUFFER_BYTES);

                long headerStart = System.nanoTime();
                copyRange(source, output, task.headerBoundary(), buffer);
                recordPhase(task.taskId(), stats, "local-header-copy", System.nanoTime() - headerStart, true);

                long payloadStart = System.nanoTime();
                copyRange(source, output, task.chunkBoundary(), buffer);
                recordPhase(task.taskId(), stats, "local-payload-copy", System.nanoTime() - payloadStart, true);
            }

            return chunkFile;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to prepare task chunk", e);
        }
    }

    private QueryResult executeSql(UUID taskId, Path chunkFile, CsvSchema schema, String sql, boolean isLocal, PhaseStats stats) {
        long initStart = System.nanoTime();
        synchronized (duckDbLock) {
            try {
                Connection connection = duckDbConnection();
                try (Statement statement = connection.createStatement()) {
                    recordPhase(taskId, stats, "duckdb-init", System.nanoTime() - initStart, isLocal);

                    long viewStart = System.nanoTime();
                    String path = escapeSqlPath(chunkFile);
                    statement.execute("CREATE OR REPLACE TEMP VIEW input_table AS SELECT * FROM read_csv('"
                            + path + "', HEADER=true, AUTO_DETECT=false, columns=" + columnsMap(schema) + ")");
                    recordPhase(taskId, stats, "duckdb-view", System.nanoTime() - viewStart, isLocal);

                    long queryStart = System.nanoTime();
                    try (ResultSet resultSet = statement.executeQuery(sql)) {
                        QueryResult result = QueryResult.from(resultSet);
                        recordPhase(taskId, stats, "duckdb-query", System.nanoTime() - queryStart, isLocal);
                        return result;
                    }
                }
            } catch (SQLException e) {
                log.warn("Task SQL failed for chunk {}: {}", chunkFile, e.getMessage());
                throw new IllegalStateException("Task execution failed: " + e.getMessage(), e);
            }
        }
    }

    private void recordPhase(UUID taskId, PhaseStats stats, String phase, long nanos, boolean isLocal) {
        metricsCollector.recordTaskPhase(taskId, phase, nanos, isLocal);
        if (stats != null) {
            stats.recordPhase(phase, nanos);
        }
    }

    private Connection duckDbConnection() throws SQLException {
        if (duckDbConnection == null || duckDbConnection.isClosed()) {
            duckDbConnection = DriverManager.getConnection("jdbc:duckdb:");
        }
        return duckDbConnection;
    }

    @EventListener
    public void onJobCompleted(JobCompletedEvent event) {
        tempCleanupExecutor.execute(this::cleanupDeferredLocalTempFiles);
    }

    private void cleanupDeferredLocalTempFiles() {
        Path file;
        int deleted = 0;
        long started = System.nanoTime();
        while ((file = deferredLocalTempFiles.poll()) != null) {
            deleteTempFile(file);
            deleted++;
        }

        if (deleted > 0) {
            log.info("Deleted {} deferred local task chunk file(s) after job completion in {}ms",
                    deleted, (System.nanoTime() - started) / 1_000_000);
        }
    }

    private void copyRange(FileChannel source,
                           FileChannel output,
                           ChunkBoundary boundary,
                           ByteBuffer buffer) throws IOException {
        source.position(boundary.startByte());
        long remaining = boundary.endByte() - boundary.startByte();

        while (remaining > 0) {
            buffer.clear();
            buffer.limit((int) Math.min(buffer.capacity(), remaining));

            int read = source.read(buffer);
            if (read == -1) {
                throw new EOFException("Source CSV ended before chunk boundary could be read");
            }

            buffer.flip();
            while (buffer.hasRemaining()) {
                output.write(buffer);
            }
            remaining -= read;
        }
    }

    private String escapeSqlPath(Path path) {
        return path.toAbsolutePath().toString()
                .replace("\\", "/")
                .replace("'", "''");
    }

    private String columnsMap(CsvSchema schema) {
        StringBuilder columns = new StringBuilder("{");
        for (int i = 0; i < schema.columns().size(); i++) {
            ColumnDefinition column = schema.columns().get(i);
            if (i > 0) {
                columns.append(", ");
            }
            columns.append("'")
                    .append(escapeSqlString(column.name()))
                    .append("': '")
                    .append(escapeSqlString(column.type()))
                    .append("'");
        }
        columns.append("}");
        return columns.toString();
    }

    private String escapeSqlString(String value) {
        return value.replace("'", "''");
    }

    private void deleteTempFile(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("Failed to delete task chunk file {}: {}", file, e.getMessage());
        }
    }

    private static ThreadFactory namedThreadFactory(String threadName) {
        return runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(true);
            return thread;
        };
    }

    private String shortId(UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
    }

    @Override
    public void destroy() {
        tempCleanupExecutor.shutdownNow();
        cleanupDeferredLocalTempFiles();

        synchronized (duckDbLock) {
            if (duckDbConnection == null) {
                return;
            }

            try {
                duckDbConnection.close();
            } catch (SQLException e) {
                log.warn("Failed to close DuckDB connection: {}", e.getMessage());
            } finally {
                duckDbConnection = null;
            }
        }
    }
}
