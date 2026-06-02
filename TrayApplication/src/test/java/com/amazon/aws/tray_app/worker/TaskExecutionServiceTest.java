package com.amazon.aws.tray_app.worker;

import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.dto.LocalTaskAssignment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TaskExecutionServiceTest {

    private final TaskExecutionService taskExecutionService = new TaskExecutionService();

    @TempDir
    Path tempDir;

    @Test
    void execute_runsPerChunkSqlOnCsvChunk() throws Exception {
        Path csv = tempDir.resolve("data.csv");
        String content = "name,sales\nA,10\nB,20\n";
        Files.writeString(csv, content);

        long startByte = content.indexOf("A,10");
        LocalTaskAssignment task = new LocalTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                csv,
                new ChunkBoundary(0, startByte),
                new ChunkBoundary(startByte, content.length()),
                new CsvSchema(List.of(
                        new ColumnDefinition("name", "VARCHAR"),
                        new ColumnDefinition("sales", "INTEGER"))),
                "SELECT SUM(sales) AS total_sales FROM input_table");

        QueryResult result = taskExecutionService.execute(task);

        assertThat(result.columns()).containsExactly("total_sales");
        assertThat(result.rows()).hasSize(1);
    }
}
