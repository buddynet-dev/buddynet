package com.amazon.aws.tray_app.worker.execution;

import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.worker.assignment.WorkerTaskAssignment;
import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.dto.LocalTaskAssignment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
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

/**
 * Executes a claimed task's CSV chunk with DuckDB.
 */
@Service
public class TaskExecutionService {

    private static final Logger log = LoggerFactory.getLogger(TaskExecutionService.class);

    public QueryResult executeLocal(LocalTaskAssignment task) {
        Path chunkFile = createLocalChunkFile(task);

        try {
            return executeSql(chunkFile, task.schema(), task.perChunkSql());
        } finally {
            deleteTempFile(chunkFile);
        }
    }

    public QueryResult executeRemote(WorkerTaskAssignment task) {
        try {
            return executeSql(task.chunkFile(), task.schema(), task.perChunkSql());
        } finally {
            deleteTempFile(task.chunkFile());
        }
    }

    private Path createLocalChunkFile(LocalTaskAssignment task) {
        if (!Files.isReadable(task.sourceFile())) {
            throw new IllegalStateException("Task file is not readable: " + task.sourceFile());
        }

        try {
            Path chunkFile = Files.createTempFile("tray-task-", ".csv");
            try (OutputStream output = Files.newOutputStream(chunkFile, StandardOpenOption.WRITE)) {
                copyRange(task.sourceFile(), output, task.headerBoundary());
                copyRange(task.sourceFile(), output, task.chunkBoundary());
            }

            return chunkFile;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to prepare task chunk", e);
        }
    }

    private QueryResult executeSql(Path chunkFile, CsvSchema schema, String sql) {
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:");
             Statement statement = connection.createStatement()) {
            String path = escapeSqlPath(chunkFile);
            statement.execute("CREATE TEMP VIEW input_table AS SELECT * FROM read_csv('"
                    + path + "', HEADER=true, columns=" + columnsMap(schema) + ")");

            try (ResultSet resultSet = statement.executeQuery(sql)) {
                return QueryResult.from(resultSet);
            }
        } catch (SQLException e) {
            log.warn("Task SQL failed for chunk {}: {}", chunkFile, e.getMessage());
            throw new IllegalStateException("Task execution failed: " + e.getMessage(), e);
        }
    }

    private void copyRange(Path sourceFile, OutputStream output, ChunkBoundary boundary) throws IOException {
        try (FileChannel channel = FileChannel.open(sourceFile, StandardOpenOption.READ)) {
            ByteBuffer buffer = ByteBuffer.allocate(8192);
            long position = boundary.startByte();
            while (position < boundary.endByte()) {
                buffer.clear();
                channel.position(position);
                int limit = (int) Math.min(buffer.capacity(), boundary.endByte() - position);
                buffer.limit(limit);

                int read = channel.read(buffer);
                if (read == -1) {
                    break;
                }

                output.write(buffer.array(), 0, read);
                position += read;
            }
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
}
