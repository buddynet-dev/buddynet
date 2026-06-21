package com.amazon.aws.tray_app.worker.execution;

import com.amazon.aws.tray_app.instrumentation.NoOpTaskMetricsCollector;
import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.query.dto.ResultTransportFormat;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.tray_app.source.task.dto.TaskExecutionPlan;
import com.amazon.aws.tray_app.utils.io.CsvChunkStreamWriter;
import com.amazon.aws.tray_app.worker.assignment.WorkerTaskAssignment;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.time.Duration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class TaskExecutionServiceTest {

    private TaskChunkFileManager chunkFileManager;
    private DuckDbTaskExecutor duckDbTaskExecutor;
    private TaskExecutionService taskExecutionService;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        NoOpTaskMetricsCollector metricsCollector = new NoOpTaskMetricsCollector();
        chunkFileManager = new TaskChunkFileManager(metricsCollector, new CsvChunkStreamWriter());
        duckDbTaskExecutor = new DuckDbTaskExecutor(metricsCollector, 8192);
        taskExecutionService = new TaskExecutionService(chunkFileManager, duckDbTaskExecutor);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        chunkFileManager.destroy();
        duckDbTaskExecutor.destroy();
    }

    @Test
    void execute_runsPerChunkSqlOnCsvChunk() throws Exception {
        Path csv = tempDir.resolve("data.csv");
        String content = "name,sales\nA,10\nB,20\n";
        Files.writeString(csv, content);

        WorkerTaskAssignment task = new WorkerTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                executionPlan("SELECT SUM(sales) AS total_sales FROM input_table"),
                csv,
                null,
                true);

        QueryResult result = taskExecutionService.executeRemote(task, null);

        assertThat(result.columns()).containsExactly("total_sales");
        assertThat(result.rows()).hasSize(1);

        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(csv).doesNotExist());
    }

    @Test
    void executeRemote_whenDuckDbFails_deletesChunkFile() throws Exception {
        Path csv = tempDir.resolve("data.csv");
        Files.writeString(csv, "name,sales\nA,10\n");
        WorkerTaskAssignment task = new WorkerTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                executionPlan("SELECT missing_column FROM input_table"),
                csv,
                null,
                true);

        assertThatThrownBy(() -> taskExecutionService.executeRemote(task, null))
                .isInstanceOf(IllegalStateException.class);

        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(csv).doesNotExist());
    }

    @Test
    void executeLocal_materializesHeaderAndAssignedRange() throws Exception {
        Path csv = tempDir.resolve("source.csv");
        String content = "name,sales\nA,10\nB,20\n";
        Files.writeString(csv, content);
        int headerEnd = content.indexOf('\n') + 1;
        int firstRowEnd = content.indexOf('\n', headerEnd) + 1;
        LocalTaskAssignment task = new LocalTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                csv,
                new ChunkBoundary(0, headerEnd),
                new ChunkBoundary(headerEnd, firstRowEnd),
                null,
                executionPlan("SELECT SUM(sales) AS total_sales FROM input_table"));

        QueryResult result = taskExecutionService.executeLocal(task, null);

        assertThat(((Number) result.rows().get(0).get(0)).longValue()).isEqualTo(10L);
    }

    @Test
    void executeLocal_reusesPreparedChunkWithoutDeletingIt() throws Exception {
        Path source = Files.writeString(
                tempDir.resolve("source.csv"),
                "name,sales\nA,10\nB,20\n");
        Path prepared = Files.writeString(
                tempDir.resolve("prepared.csv"),
                "name,sales\nA,10\n");
        LocalTaskAssignment task = new LocalTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                source,
                new ChunkBoundary(0, 11),
                new ChunkBoundary(11, 16),
                prepared,
                executionPlan("SELECT SUM(sales) AS total_sales FROM input_table"));

        QueryResult result = taskExecutionService.executeLocal(task, null);

        assertThat(((Number) result.rows().get(0).get(0)).longValue()).isEqualTo(10L);
        assertThat(prepared).exists();
        assertThat(chunkFileManager.deferredLocalFileCount(task.jobId())).isZero();
    }

    @Test
    void onJobFailed_cleansDeferredLocalFilesForThatJob() throws Exception {
        UUID jobId = UUID.randomUUID();
        Path chunkFile = Files.writeString(tempDir.resolve("failed-job-chunk.csv"), "name,sales\nA,10\n");

        chunkFileManager.deferLocalCleanup(jobId, chunkFile);
        assertThat(chunkFileManager.deferredLocalFileCount(jobId)).isEqualTo(1);

        chunkFileManager.onJobFailed(new com.amazon.aws.tray_app.source.job.JobFailedEvent(jobId));

        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(chunkFile).doesNotExist());
    }

    @Test
    void terminalJob_cleansFileDeferredAfterTerminalEvent() throws Exception {
        UUID jobId = UUID.randomUUID();
        Path chunkFile = Files.writeString(tempDir.resolve("late-failed-job-chunk.csv"), "name,sales\nA,10\n");

        chunkFileManager.markLocalTaskActive(jobId);
        chunkFileManager.onJobFailed(new com.amazon.aws.tray_app.source.job.JobFailedEvent(jobId));
        chunkFileManager.deferLocalCleanup(jobId, chunkFile);

        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(chunkFile).doesNotExist());

        Path laterFile = Files.writeString(tempDir.resolve("later-file.csv"), "name,sales\nB,20\n");
        chunkFileManager.deferLocalCleanup(jobId, laterFile);
        assertThat(chunkFileManager.deferredLocalFileCount(jobId)).isEqualTo(1);
    }

    @Test
    void completedJobs_withoutActiveLocalTasks_doNotAccumulateTerminalMarkers() throws Exception {
        UUID lastJobId = null;
        for (int i = 0; i < 100; i++) {
            lastJobId = UUID.randomUUID();
            chunkFileManager.onJobCompleted(
                    new com.amazon.aws.tray_app.source.job.JobCompletedEvent(lastJobId));
        }

        Path chunkFile = Files.writeString(tempDir.resolve("completed-job-file.csv"), "name,sales\nA,10\n");
        chunkFileManager.deferLocalCleanup(lastJobId, chunkFile);
        assertThat(chunkFileManager.deferredLocalFileCount(lastJobId)).isEqualTo(1);
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(
                new ColumnDefinition("name", "VARCHAR"),
                new ColumnDefinition("sales", "BIGINT")
        ));
    }

    private static TaskExecutionPlan executionPlan(String sql) {
        return new TaskExecutionPlan(
                sql,
                schema(),
                ResultTransportFormat.QUERY_RESULT_JSON);
    }
}

