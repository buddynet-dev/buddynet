package com.amazon.aws.tray_app.worker.execution;

import com.amazon.aws.tray_app.instrumentation.NoOpTaskMetricsCollector;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.worker.assignment.WorkerTaskAssignment;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.time.Duration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class TaskExecutionServiceTest {

    private final TaskExecutionService taskExecutionService =
            new TaskExecutionService(new NoOpTaskMetricsCollector());

    @TempDir
    Path tempDir;

    @Test
    void execute_runsPerChunkSqlOnCsvChunk() throws Exception {
        Path csv = tempDir.resolve("data.csv");
        String content = "name,sales\nA,10\nB,20\n";
        Files.writeString(csv, content);

        WorkerTaskAssignment task = new WorkerTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "SELECT SUM(sales) AS total_sales FROM input_table",
                schema(),
                csv);

        QueryResult result = taskExecutionService.executeRemote(task, null);

        assertThat(result.columns()).containsExactly("total_sales");
        assertThat(result.rows()).hasSize(1);
        assertThat(csv).exists();

        taskExecutionService.cleanupRemoteTaskFile(task);

        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(csv).doesNotExist());
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(
                new ColumnDefinition("name", "VARCHAR"),
                new ColumnDefinition("sales", "BIGINT")
        ));
    }
}

