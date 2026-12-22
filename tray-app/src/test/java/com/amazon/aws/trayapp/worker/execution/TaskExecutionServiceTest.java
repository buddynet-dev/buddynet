package com.amazon.aws.trayapp.worker.execution;

import com.amazon.aws.trayapp.arrow.ArrowMemory;
import com.amazon.aws.trayapp.instrumentation.NoOpTaskMetricsCollector;
import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;
import com.amazon.aws.trayapp.source.query.dto.ResultTransportFormat;
import com.amazon.aws.trayapp.source.schema.ColumnDefinition;
import com.amazon.aws.trayapp.source.schema.CsvDialect;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import com.amazon.aws.trayapp.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.trayapp.source.task.dto.TaskExecutionPlan;
import com.amazon.aws.trayapp.utils.io.CsvChunkStreamWriter;
import com.amazon.aws.trayapp.worker.assignment.WorkerTaskAssignment;
import com.amazon.aws.trayapp.worker.result.QueryResult;
import com.amazon.aws.trayapp.worker.result.QueryResultArtifact;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.ipc.ArrowStreamReader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.time.Duration;
import java.io.InputStream;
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
        duckDbTaskExecutor = new DuckDbTaskExecutor(metricsCollector, 2);
        duckDbTaskExecutor.initialize();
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

        chunkFileManager.onJobFailed(new com.amazon.aws.trayapp.source.job.JobFailedEvent(jobId));

        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(chunkFile).doesNotExist());
    }

    @Test
    void terminalJob_cleansFileDeferredAfterTerminalEvent() throws Exception {
        UUID jobId = UUID.randomUUID();
        Path chunkFile = Files.writeString(tempDir.resolve("late-failed-job-chunk.csv"), "name,sales\nA,10\n");

        chunkFileManager.markLocalTaskActive(jobId);
        chunkFileManager.onJobFailed(new com.amazon.aws.trayapp.source.job.JobFailedEvent(jobId));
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
                    new com.amazon.aws.trayapp.source.job.JobCompletedEvent(lastJobId));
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

    @Test
    void executeRemoteArrow_writesBatchedArtifactWithoutMaterializingRows() throws Exception {
        Path csv = tempDir.resolve("arrow-data.csv");
        Files.writeString(csv, "name,sales\nA,10\nB,20\nC,30\n");
        WorkerTaskAssignment task = new WorkerTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                arrowExecutionPlan("SELECT name, sales FROM input_table ORDER BY sales"),
                csv,
                null,
                true);

        Path artifactPath;
        try (QueryResultArtifact artifact =
                     taskExecutionService.executeRemoteArrow(task, null)) {
            artifactPath = artifact.path();
            assertThat(artifact.path()).exists();
            assertThat(artifact.sizeBytes()).isPositive();

            try (RootAllocator allocator = ArrowMemory.rootAllocator();
                 InputStream input = Files.newInputStream(artifact.path());
                 ArrowStreamReader reader = new ArrowStreamReader(input, allocator)) {
                long rowCount = 0;
                while (reader.loadNextBatch()) {
                    rowCount += reader.getVectorSchemaRoot().getRowCount();
                }
                assertThat(rowCount).isEqualTo(3);
                assertThat(reader.getVectorSchemaRoot().getSchema().getFields())
                        .extracting(field -> field.getName())
                        .containsExactly("name", "sales");
            }
        }

        assertThat(artifactPath).doesNotExist();
        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(csv).doesNotExist());
    }

    @Test
    void executeLocalArrow_preservesPreparedChunkOwnership() throws Exception {
        Path source = Files.writeString(
                tempDir.resolve("arrow-source.csv"),
                "name,sales\nA,10\nB,20\n");
        Path prepared = Files.writeString(
                tempDir.resolve("arrow-prepared.csv"),
                "name,sales\nA,10\n");
        LocalTaskAssignment task = new LocalTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                source,
                new ChunkBoundary(0, 11),
                new ChunkBoundary(11, 16),
                prepared,
                arrowExecutionPlan("SELECT name, sales FROM input_table"));

        try (QueryResultArtifact artifact =
                     taskExecutionService.executeLocalArrow(task, null)) {
            assertThat(artifact.path()).exists();
            assertThat(artifact.sizeBytes()).isPositive();
        }

        assertThat(prepared).exists();
        assertThat(chunkFileManager.deferredLocalFileCount(task.jobId())).isZero();
    }

    @Test
    void executeRemote_cannotReadOrWriteOtherFiles() throws Exception {
        Path secret = Files.writeString(tempDir.resolve("secret.txt"), "private");
        Path target = tempDir.resolve("written.csv");

        for (String sql : List.of(
                "SELECT content FROM read_text('" + secret + "')",
                "SELECT * FROM glob('" + tempDir + "/*')",
                "COPY (SELECT 1) TO '" + target + "'",
                "SET enable_external_access=true")) {
            assertThatThrownBy(() -> taskExecutionService.executeRemote(remoteTask(sql), null))
                    .as(sql)
                    .isInstanceOf(IllegalStateException.class);
        }
        assertThat(target).doesNotExist();
    }

    @Test
    void executeRemote_readsTheChunkWithTheSourceDialect() throws Exception {
        Path csv = Files.writeString(
                tempDir.resolve("european.csv"), "id;hired\n1;03/04/2021\n");
        CsvSchema schema = new CsvSchema(
                List.of(new ColumnDefinition("id", "BIGINT"), new ColumnDefinition("hired", "DATE")),
                new CsvDialect(";", "\"", "\"", "%d/%m/%Y", null));
        WorkerTaskAssignment task = new WorkerTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                new TaskExecutionPlan(
                        "SELECT month(hired) AS m FROM input_table",
                        schema,
                        ResultTransportFormat.QUERY_RESULT_JSON),
                csv,
                null,
                true);

        QueryResult result = taskExecutionService.executeRemote(task, null);

        assertThat(((Number) result.rows().getFirst().getFirst()).intValue()).isEqualTo(4);
    }

    @Test
    void onJobCanceled_interruptsTheRunningLocalQuery() throws Exception {
        Path csv = Files.writeString(tempDir.resolve("small.csv"), "name,sales\nA,10\n");
        LocalTaskAssignment task = new LocalTaskAssignment(
                UUID.randomUUID(), UUID.randomUUID(), csv,
                new ChunkBoundary(0, 11), new ChunkBoundary(11, 16), csv,
                executionPlan("SELECT count(*) FROM input_table, range(300000000) a(x), "
                        + "range(1000) b(y) WHERE hash(x * y) % 7 = 3"));

        var running = java.util.concurrent.CompletableFuture.runAsync(
                () -> taskExecutionService.executeLocal(task, null));
        // Canceling before the query starts does nothing, so keep asking until it stops.
        await().atMost(Duration.ofSeconds(20)).until(() -> {
            duckDbTaskExecutor.onJobCanceled(
                    new com.amazon.aws.trayapp.source.job.JobCanceledEvent(task.jobId()));
            return running.isDone();
        });

        assertThat(running).isCompletedExceptionally();
    }

    private WorkerTaskAssignment remoteTask(String sql) throws Exception {
        Path csv = Files.createTempFile(tempDir, "chunk", ".csv");
        Files.writeString(csv, "name,sales\nA,10\n");
        return new WorkerTaskAssignment(
                UUID.randomUUID(), UUID.randomUUID(), executionPlan(sql), csv, null, true);
    }

    private static TaskExecutionPlan executionPlan(String sql) {
        return new TaskExecutionPlan(
                sql,
                schema(),
                ResultTransportFormat.QUERY_RESULT_JSON);
    }

    private static TaskExecutionPlan arrowExecutionPlan(String sql) {
        return new TaskExecutionPlan(
                sql,
                schema(),
                ResultTransportFormat.ARROW_IPC_STREAM);
    }
}

