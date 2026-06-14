package com.amazon.aws.tray_app.source.task.result;

import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResultMergeServiceTest {

    private final ResultMergeService resultMergeService = new ResultMergeService();
    private final UUID jobId = UUID.randomUUID();

    @Test
    void merge_combinesPartialResultsWithCombineSql() {
        resultMergeService.start(jobId);
        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result(10));
        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result(20));

        QueryResult merged = resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results");

        assertThat(merged.columns()).containsExactly("total_sales");
        Number totalSales = (Number) merged.rows().getFirst().getFirst();
        assertThat(totalSales.intValue()).isEqualTo(30);
        assertThat(resultMergeService.mergedResult()).contains(merged);
    }

    @Test
    void addPartialResult_ignoresDuplicateTaskResult() {
        UUID taskId = UUID.randomUUID();

        resultMergeService.start(jobId);
        resultMergeService.addPartialResult(jobId, taskId, result(10));
        resultMergeService.addPartialResult(jobId, taskId, result(20));

        assertThat(resultMergeService.partialResultCount()).isEqualTo(1);
        QueryResult merged = resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results");
        Number totalSales = (Number) merged.rows().getFirst().getFirst();
        assertThat(totalSales.intValue()).isEqualTo(10);
    }

    @Test
    void addPartialResult_keepsSameValueFromDifferentTasks() {
        resultMergeService.start(jobId);
        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result(10));
        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), result(10));

        assertThat(resultMergeService.partialResultCount()).isEqualTo(2);
        QueryResult merged = resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results");
        Number totalSales = (Number) merged.rows().getFirst().getFirst();
        assertThat(totalSales.intValue()).isEqualTo(20);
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
    void merge_preservesAppenderInsertedTypesAndNulls() {
        resultMergeService.start(jobId);
        LocalDateTime createdAt = LocalDateTime.of(2026, 6, 6, 17, 45);

        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), new QueryResult(
                List.of("id", "score", "active", "name", "created_at"),
                List.of("BIGINT", "DOUBLE", "BOOLEAN", "VARCHAR", "TIMESTAMP"),
                List.of(
                        List.of(1L, 2.5, true, "Alice", createdAt),
                        Arrays.asList(2L, 3.5, false, null, createdAt.plusHours(1))
                )));

        QueryResult merged = resultMergeService.merge("""
                SELECT
                  SUM(id) AS id_sum,
                  AVG(score) AS avg_score,
                  COUNT(*) FILTER (WHERE active) AS active_count,
                  COUNT(*) FILTER (WHERE name IS NULL) AS null_names,
                  MIN(created_at) AS first_created_at
                FROM partial_results
                """);

        List<Object> row = merged.rows().getFirst();
        assertThat(((Number) row.get(0)).longValue()).isEqualTo(3L);
        assertThat(((Number) row.get(1)).doubleValue()).isEqualTo(3.0);
        assertThat(((Number) row.get(2)).longValue()).isEqualTo(1L);
        assertThat(((Number) row.get(3)).longValue()).isEqualTo(1L);
        assertThat(row.get(4)).isEqualTo(Timestamp.valueOf(createdAt));
    }

    @Test
    void addPartialResult_normalizesNegativeScaleDecimalValues() {
        resultMergeService.start(jobId);

        resultMergeService.addPartialResult(jobId, UUID.randomUUID(), new QueryResult(
                List.of("total_sales"),
                List.of("DECIMAL"),
                List.of(List.of(new BigDecimal("1E+3")))));

        QueryResult merged = resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results");

        Number totalSales = (Number) merged.rows().getFirst().getFirst();
        assertThat(totalSales.longValue()).isEqualTo(1000L);
    }

    @Test
    void addPartialResult_fromPreviousJobAfterRestart_isRejected() {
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

        QueryResult merged = resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results");
        Number totalSales = (Number) merged.rows().getFirst().getFirst();
        assertThat(totalSales.intValue()).isEqualTo(20);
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
}
