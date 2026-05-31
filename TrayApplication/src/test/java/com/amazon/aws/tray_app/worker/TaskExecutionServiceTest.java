package com.amazon.aws.tray_app.worker;

import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.source.task.TaskAssignmentResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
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
        TaskAssignmentResponse task = new TaskAssignmentResponse(
                UUID.randomUUID(),
                UUID.randomUUID(),
                startByte,
                content.length(),
                "SELECT SUM(sales) AS total_sales FROM input_table",
                csv.toString());

        QueryResult result = taskExecutionService.execute(task);

        assertThat(result.columns()).containsExactly("total_sales");
        assertThat(result.rows()).hasSize(1);
    }
}
