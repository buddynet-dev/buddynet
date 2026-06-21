package com.amazon.aws.tray_app.source.task.result;

import com.amazon.aws.tray_app.arrow.ArrowMemory;
import org.apache.arrow.c.ArrowArrayStream;
import org.apache.arrow.c.Data;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.ipc.ArrowReader;
import org.apache.arrow.vector.ipc.ArrowStreamReader;
import org.apache.arrow.vector.ipc.ArrowStreamWriter;
import org.duckdb.DuckDBConnection;
import org.duckdb.DuckDBDriver;
import org.duckdb.DuckDBResultSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class ArrowIpcDuckDbCompatibilityTest {

    @TempDir
    private Path tempDir;

    @Test
    void duckDbResultCanRoundTripThroughArrowIpcFile() throws Exception {
        Path arrowFile = tempDir.resolve("partial-result.arrow");

        exportDuckDbQueryToArrowIpc(arrowFile);
        assertThat(Files.size(arrowFile)).isPositive();

        try (RootAllocator allocator = ArrowMemory.rootAllocator();
             InputStream input = Files.newInputStream(arrowFile);
             ArrowStreamReader reader = new ArrowStreamReader(input, allocator);
             ArrowArrayStream arrowStream = ArrowArrayStream.allocateNew(allocator);
             DuckDBConnection connection =
                     (DuckDBConnection) DriverManager.getConnection("jdbc:duckdb:")) {
            Data.exportArrayStream(allocator, reader, arrowStream);
            connection.registerArrowStream("partial_result", arrowStream);

            try (Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery("""
                         SELECT
                             COUNT(*) AS row_count,
                             SUM(id) AS id_sum,
                             MIN(label) AS first_label,
                             MAX(amount) AS max_amount
                         FROM partial_result
                         """)) {
                assertThat(resultSet.next()).isTrue();
                assertThat(resultSet.getLong("row_count")).isEqualTo(10);
                assertThat(resultSet.getLong("id_sum")).isEqualTo(45);
                assertThat(resultSet.getString("first_label")).isEqualTo("row-0");
                assertThat(resultSet.getDouble("max_amount")).isEqualTo(22.5);
                assertThat(resultSet.next()).isFalse();
            }
        }
    }

    private void exportDuckDbQueryToArrowIpc(Path arrowFile) throws Exception {
        Properties properties = new Properties();
        properties.setProperty(DuckDBDriver.JDBC_STREAM_RESULTS, "true");
        try (var connection = DriverManager.getConnection("jdbc:duckdb:", properties);
             var statement = connection.prepareStatement("""
                     SELECT
                         i AS id,
                         'row-' || CAST(i AS VARCHAR) AS label,
                         CAST(i AS DOUBLE) * 2.5 AS amount
                     FROM generate_series(0, 9) AS rows(i)
                     """);
             DuckDBResultSet resultSet =
                     (DuckDBResultSet) statement.executeQuery();
             RootAllocator allocator = ArrowMemory.rootAllocator();
             ArrowReader reader =
                     (ArrowReader) resultSet.arrowExportStream(allocator, 4);
             OutputStream output = Files.newOutputStream(arrowFile);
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
}
