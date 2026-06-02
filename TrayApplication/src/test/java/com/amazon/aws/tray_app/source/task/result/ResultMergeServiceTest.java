package com.amazon.aws.tray_app.source.task.result;

import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResultMergeServiceTest {

    private final ResultMergeService resultMergeService = new ResultMergeService();

    @Test
    void merge_combinesPartialResultsWithCombineSql() {
        resultMergeService.start();
        resultMergeService.addPartialResult(UUID.randomUUID(), result(10));
        resultMergeService.addPartialResult(UUID.randomUUID(), result(20));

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

        resultMergeService.start();
        resultMergeService.addPartialResult(taskId, result(10));
        resultMergeService.addPartialResult(taskId, result(20));

        assertThat(resultMergeService.partialResultCount()).isEqualTo(1);
        QueryResult merged = resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results");
        Number totalSales = (Number) merged.rows().getFirst().getFirst();
        assertThat(totalSales.intValue()).isEqualTo(10);
    }

    @Test
    void addPartialResult_keepsSameValueFromDifferentTasks() {
        resultMergeService.start();
        resultMergeService.addPartialResult(UUID.randomUUID(), result(10));
        resultMergeService.addPartialResult(UUID.randomUUID(), result(10));

        assertThat(resultMergeService.partialResultCount()).isEqualTo(2);
        QueryResult merged = resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results");
        Number totalSales = (Number) merged.rows().getFirst().getFirst();
        assertThat(totalSales.intValue()).isEqualTo(20);
    }

    @Test
    void merge_whenCalledTwiceWithoutStart_throws() {
        resultMergeService.start();
        resultMergeService.addPartialResult(UUID.randomUUID(), result(10));
        resultMergeService.merge("SELECT SUM(total_sales) AS total_sales FROM partial_results");

        assertThatThrownBy(() -> resultMergeService.merge(
                "SELECT SUM(total_sales) AS total_sales FROM partial_results"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already been merged");
    }

    @Test
    void addPartialResult_whenColumnTypeIsUnsafe_throwsClearException() {
        resultMergeService.start();
        QueryResult result = new QueryResult(
                List.of("total_sales"),
                List.of("BIGINT); DROP TABLE partial_results; --"),
                List.of(List.of(10)));

        assertThatThrownBy(() -> resultMergeService.addPartialResult(UUID.randomUUID(), result))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported partial result column type");
    }

    @Test
    void addPartialResult_whenColumnsAreEmpty_throwsClearException() {
        resultMergeService.start();
        QueryResult result = new QueryResult(
                List.of(),
                List.of(),
                List.of());

        assertThatThrownBy(() -> resultMergeService.addPartialResult(UUID.randomUUID(), result))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least one column");
    }

    @Test
    void addPartialResult_whenColumnTypesDoNotMatchColumns_throwsClearException() {
        resultMergeService.start();
        QueryResult result = new QueryResult(
                List.of("total_sales", "region"),
                List.of("BIGINT"),
                List.of(List.of(10, "west")));

        assertThatThrownBy(() -> resultMergeService.addPartialResult(UUID.randomUUID(), result))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("column type count");
    }

    @Test
    void addPartialResult_whenRowValueCountDoesNotMatchColumns_throwsClearException() {
        resultMergeService.start();
        QueryResult result = new QueryResult(
                List.of("total_sales", "region"),
                List.of("BIGINT", "VARCHAR"),
                List.of(List.of(10)));

        assertThatThrownBy(() -> resultMergeService.addPartialResult(UUID.randomUUID(), result))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("row value count");
    }

    private QueryResult result(int totalSales) {
        return new QueryResult(
                List.of("total_sales"),
                List.of("BIGINT"),
                List.of(List.of(totalSales)));
    }
}
