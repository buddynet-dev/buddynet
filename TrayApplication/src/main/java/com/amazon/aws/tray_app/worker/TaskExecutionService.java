package com.amazon.aws.tray_app.worker;

import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.source.task.TaskAssignmentResponse;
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

    public QueryResult execute(TaskAssignmentResponse task) {
        Path chunkFile = createChunkFile(task);

        try {
            return executeSql(chunkFile, task.perChunkSql());
        } finally {
            deleteTempFile(chunkFile);
        }
    }

    private Path createChunkFile(TaskAssignmentResponse task) {
        Path sourceFile = Path.of(task.filePath());
        if (!Files.isReadable(sourceFile)) {
            throw new IllegalStateException("Task file is not readable: " + sourceFile);
        }

        try {
            Path chunkFile = Files.createTempFile("tray-task-", ".csv");
            long headerEnd = findHeaderEnd(sourceFile);

            try (OutputStream output = Files.newOutputStream(chunkFile, StandardOpenOption.WRITE)) {
                copyRange(sourceFile, output, 0, headerEnd);
                copyRange(sourceFile, output, task.startByte(), task.endByte());
            }

            return chunkFile;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to prepare task chunk", e);
        }
    }

    private QueryResult executeSql(Path chunkFile, String sql) {
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:");
             Statement statement = connection.createStatement()) {
            String path = escapeSqlPath(chunkFile);
            statement.execute("CREATE TEMP VIEW input_table AS SELECT * FROM read_csv_auto('" + path + "', HEADER=true)");

            try (ResultSet resultSet = statement.executeQuery(sql)) {
                return QueryResult.from(resultSet);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Task execution failed: " + e.getMessage(), e);
        }
    }

    private long findHeaderEnd(Path sourceFile) throws IOException {
        try (FileChannel channel = FileChannel.open(sourceFile, StandardOpenOption.READ)) {
            ByteBuffer buffer = ByteBuffer.allocate(1);
            long position = 0;
            while (position < channel.size()) {
                buffer.clear();
                channel.position(position);
                if (channel.read(buffer) == -1) {
                    break;
                }
                buffer.flip();
                if (buffer.get() == '\n') {
                    return position + 1;
                }
                position++;
            }
        }

        throw new IllegalArgumentException("CSV header line is missing: " + sourceFile);
    }

    private void copyRange(Path sourceFile, OutputStream output, long start, long end) throws IOException {
        try (FileChannel channel = FileChannel.open(sourceFile, StandardOpenOption.READ)) {
            ByteBuffer buffer = ByteBuffer.allocate(8192);
            long position = start;
            while (position < end) {
                buffer.clear();
                channel.position(position);
                int limit = (int) Math.min(buffer.capacity(), end - position);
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

    private void deleteTempFile(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to delete task chunk file", e);
        }
    }
}
