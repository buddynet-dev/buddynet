package com.amazon.aws.tray_app.source.task.result;

import com.amazon.aws.tray_app.arrow.ArrowMemory;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.worker.result.QueryResultArtifact;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.ipc.ArrowReader;
import org.apache.arrow.vector.ipc.ArrowStreamWriter;
import org.duckdb.DuckDBDriver;
import org.duckdb.DuckDBResultSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResultMergeServiceTest {

    private final ResultMergeService resultMergeService = new ResultMergeService();
    private final UUID jobId = UUID.randomUUID();

    @TempDir
    Path tempDir;

    @Test
    void merge_combinesPartialResultsWithCombineSql() throws Exception {
        resultMergeService.start(jobId);
        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result(10));
        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result(20));

        MergedResultArtifact merged = resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results");
        String csv = Files.readString(merged.path());

        assertThat(csv).contains("total_sales");
        assertThat(csv).contains("30");
        assertThat(resultMergeService.mergedResult()).contains(merged);
    }

    @Test
    void addPartialResult_ignoresDuplicateTaskResult() throws Exception {
        UUID taskId = UUID.randomUUID();

        resultMergeService.start(jobId);
        resultMergeService.addPartialResult(jobId, taskId, result(10));
        resultMergeService.addPartialResult(jobId, taskId, result(20));

        assertThat(resultMergeService.partialResultCount()).isEqualTo(1);
        String csv = Files.readString(resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results").path());
        assertThat(csv).contains("10");
    }

    @Test
    void addPartialResult_keepsSameValueFromDifferentTasks() throws Exception {
        resultMergeService.start(jobId);
        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result(10));
        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result(10));

        assertThat(resultMergeService.partialResultCount()).isEqualTo(2);
        String csv = Files.readString(resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results").path());
        assertThat(csv).contains("20");
    }

    @Test
    void merge_whenCalledTwiceWithoutStart_throws() {
        resultMergeService.start(jobId);
        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result(10));
        resultMergeService.merge("SELECT SUM(total_sales) AS total_sales FROM partial_results");

        assertThatThrownBy(() -> resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already been merged");
    }

    @Test
    void addPartialResult_whenColumnTypeIsUnsafe_throwsClearException() {
        resultMergeService.start(jobId);
        QueryResult result = new QueryResult(
                List.of("total_sales"),
                List.of("BIGINT); DROP TABLE partial_results; --"),
                List.of(List.of(10)));

        assertThatThrownBy(() -> resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported partial result column type");
    }

    @Test
    void addPartialResult_whenColumnsAreEmpty_throwsClearException() {
        resultMergeService.start(jobId);
        QueryResult result = new QueryResult(
                List.of(),
                List.of(),
                List.of());

        assertThatThrownBy(() -> resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least one column");
    }

    @Test
    void addPartialResult_whenColumnTypesDoNotMatchColumns_throwsClearException() {
        resultMergeService.start(jobId);
        QueryResult result = new QueryResult(
                List.of("total_sales", "region"),
                List.of("BIGINT"),
                List.of(List.of(10, "west")));

        assertThatThrownBy(() -> resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("column type count");
    }

    @Test
    void addPartialResult_whenRowValueCountDoesNotMatchColumns_throwsClearException() {
        resultMergeService.start(jobId);
        QueryResult result = new QueryResult(
                List.of("total_sales", "region"),
                List.of("BIGINT", "VARCHAR"),
                List.of(List.of(10)));

        assertThatThrownBy(() -> resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("row value count");
    }

    @Test
    void merge_preservesAppenderInsertedTypesAndNulls() throws Exception {
        resultMergeService.start(jobId);
        LocalDateTime createdAt = LocalDateTime.of(2026, 6, 6, 17, 45);

        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), new QueryResult(
                List.of("id", "score", "active", "name", "created_at"),
                List.of("BIGINT", "DOUBLE", "BOOLEAN", "VARCHAR", "TIMESTAMP"),
                List.of(
                        List.of(1L, 2.5, true, "Alice", createdAt),
                        Arrays.asList(2L, 3.5, false, null, createdAt.plusHours(1))
                )));

        MergedResultArtifact merged = resultMergeService.merge("""
                SELECT
                  SUM(id) AS id_sum,
                  AVG(score) AS avg_score,
                  COUNT(*) FILTER (WHERE active) AS active_count,
                  COUNT(*) FILTER (WHERE name IS NULL) AS null_names,
                  MIN(created_at) AS first_created_at
                FROM partial_results
                """);
        String csv = Files.readString(merged.path());

        assertThat(csv).contains("id_sum,avg_score,active_count,null_names,first_created_at");
        assertThat(csv).contains("3");
        assertThat(csv).contains("1,1");
        assertThat(csv).contains("2026-06-06 17:45:00");
    }

    @Test
    void addPartialResult_normalizesNegativeScaleDecimalValues() throws Exception {
        resultMergeService.start(jobId);

        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), new QueryResult(
                List.of("total_sales"),
                List.of("DECIMAL"),
                List.of(List.of(new BigDecimal("1E+3")))));

        String csv = Files.readString(resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results").path());
        assertThat(csv).contains("1000");
    }

    @Test
    void addPartialResult_fromPreviousJobAfterRestart_isRejected() throws Exception {
        UUID previousJobId = UUID.randomUUID();
        UUID currentJobId = UUID.randomUUID();

        resultMergeService.start(previousJobId);
        resultMergeService.start(currentJobId);

        boolean staleResultRecorded = resultMergeService.addPartialResult(
                previousJobId, UUID.randomUUID(), result(10));
        boolean currentResultRecorded = resultMergeService.addPartialResult(
                currentJobId, UUID.randomUUID(), result(20));

        assertThat(staleResultRecorded).isFalse();
        assertThat(currentResultRecorded).isTrue();
        assertThat(resultMergeService.partialResultCount()).isEqualTo(1);

        String csv = Files.readString(resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results").path());
        assertThat(csv).contains("20");
    }

    @Test
    void addPartialResult_importsArrowArtifactDirectlyIntoDuckDb() throws Exception {
        Path firstArrow = exportArrowPartial("first.arrow", 10, 15);
        Path secondArrow = exportArrowPartial("second.arrow", 20, 25);

        resultMergeService.start(jobId);
        try (QueryResultArtifact first = new QueryResultArtifact(firstArrow, Files.size(firstArrow));
             QueryResultArtifact second = new QueryResultArtifact(secondArrow, Files.size(secondArrow))) {
            assertThat(resultMergeService.addPartialResult(
                    jobId,
                    UUID.randomUUID(),
                    first)).isTrue();
            assertThat(resultMergeService.addPartialResult(
                    jobId,
                    UUID.randomUUID(),
                    second)).isTrue();
        }

        MergedResultArtifact merged = resultMergeService.merge("""
                SELECT
                  SUM(total_sales) AS total_sales,
                  COUNT(*) AS row_count
                FROM partial_results
                """);
        String csv = Files.readString(merged.path());

        assertThat(csv).contains("total_sales,row_count");
        assertThat(csv).contains("70,4");
    }

    @Test
    void cancel_clearsPartialResultsAndRejectsLateResults() {
        resultMergeService.start(jobId);
        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result(10));

        assertThat(resultMergeService.cancel(jobId)).isTrue();

        assertThat(resultMergeService.partialResultCount()).isZero();
        assertThat(resultMergeService.mergedResult()).isEmpty();
        assertThat(resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result(20))).isFalse();
    }

    @Test
    void cancel_whenJobDoesNotOwnStore_returnsFalse() {
        resultMergeService.start(jobId);

        assertThat(resultMergeService.cancel(UUID.randomUUID())).isFalse();
        assertThat(resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result(10))).isTrue();
    }

    private QueryResult result(int totalSales) {
        return new QueryResult(
                List.of("total_sales"),
                List.of("BIGINT"),
                List.of(List.of(totalSales)));
    }

    private Path exportArrowPartial(String fileName, int firstValue, int secondValue) throws Exception {
        Path arrowFile = tempDir.resolve(fileName);
        Properties properties = new Properties();
        properties.setProperty(DuckDBDriver.JDBC_STREAM_RESULTS, "true");
        try (var connection = DriverManager.getConnection("jdbc:duckdb:", properties);
             var statement = connection.prepareStatement("""
                     SELECT *
                     FROM (VALUES
                         (?),
                         (?)
                     ) AS rows(total_sales)
                     """)) {
            statement.setInt(1, firstValue);
            statement.setInt(2, secondValue);
            try (DuckDBResultSet resultSet =
                         (DuckDBResultSet) statement.executeQuery();
                 RootAllocator allocator = ArrowMemory.rootAllocator();
                 ArrowReader reader =
                         (ArrowReader) resultSet.arrowExportStream(allocator, 2);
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
        return arrowFile;
    }
}
