package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.query.dto.ResultTransportFormat;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResultTransportStrategyServiceTest {

    private GroupCardinalityEstimator estimator;
    private CsvSchema schema;
    private Path sourceFile;

    @BeforeEach
    void setUp() {
        estimator = mock(GroupCardinalityEstimator.class);
        schema = new CsvSchema(List.of(
                new ColumnDefinition("id", "INTEGER"),
                new ColumnDefinition("region", "VARCHAR"),
                new ColumnDefinition("sales", "DOUBLE"),
                new ColumnDefinition("profit", "DOUBLE")));
        sourceFile = Path.of("input.csv");
    }

    @Test
    void pureAggregateWithoutGroupByUsesJson() {
        ResultTransportStrategyService service = service("auto");

        ResultTransportFormat format = service.choose(
                "SELECT COUNT(*) FROM data",
                sourceFile,
                schema);

        assertThat(format).isEqualTo(ResultTransportFormat.QUERY_RESULT_JSON);
        verify(estimator, never()).estimate(any(), any(), any(), anyInt());
    }

    @Test
    void multiplePureAggregatesWithoutGroupByUseJson() {
        ResultTransportStrategyService service = service("auto");

        ResultTransportFormat format = service.choose(
                "SELECT SUM(sales), AVG(profit) FROM data",
                sourceFile,
                schema);

        assertThat(format).isEqualTo(ResultTransportFormat.QUERY_RESULT_JSON);
        verify(estimator, never()).estimate(any(), any(), any(), anyInt());
    }

    @Test
    void detailSelectWithoutGroupByUsesArrow() {
        ResultTransportStrategyService service = service("auto");

        ResultTransportFormat format = service.choose(
                "SELECT id, region, sales FROM data ORDER BY sales DESC",
                sourceFile,
                schema);

        assertThat(format).isEqualTo(ResultTransportFormat.ARROW_IPC_STREAM);
        verify(estimator, never()).estimate(any(), any(), any(), anyInt());
    }

    @Test
    void lowCardinalityGroupByUsesJson() {
        when(estimator.estimate(eq(sourceFile), eq(schema), any(), eq(10_000)))
                .thenReturn(GroupCardinalityEstimate.certain(10_000, 100));
        ResultTransportStrategyService service = service("auto");

        ResultTransportFormat format = service.choose(
                "SELECT region, SUM(sales) FROM data GROUP BY region",
                sourceFile,
                schema);

        assertThat(format).isEqualTo(ResultTransportFormat.QUERY_RESULT_JSON);
    }

    @Test
    void highCardinalityGroupByUsesArrow() {
        when(estimator.estimate(eq(sourceFile), eq(schema), any(), eq(10_000)))
                .thenReturn(GroupCardinalityEstimate.certain(10_000, 8_000));
        ResultTransportStrategyService service = service("auto");

        ResultTransportFormat format = service.choose(
                "SELECT id, SUM(sales) FROM data GROUP BY id",
                sourceFile,
                schema);

        assertThat(format).isEqualTo(ResultTransportFormat.ARROW_IPC_STREAM);
    }

    @Test
    void uncertainGroupByUsesConfiguredFallback() {
        when(estimator.estimate(eq(sourceFile), eq(schema), any(), eq(10_000)))
                .thenReturn(GroupCardinalityEstimate.unknown());
        ResultTransportStrategyService service = service("auto");

        ResultTransportFormat format = service.choose(
                "SELECT region, SUM(sales) FROM data GROUP BY region",
                sourceFile,
                schema);

        assertThat(format).isEqualTo(ResultTransportFormat.ARROW_IPC_STREAM);
    }

    @Test
    void smallSampleUsesJsonEvenWhenRatioIsHigh() {
        when(estimator.estimate(eq(sourceFile), eq(schema), any(), eq(10_000)))
                .thenReturn(GroupCardinalityEstimate.certain(20, 20));
        ResultTransportStrategyService service = service("auto");

        ResultTransportFormat format = service.choose(
                "SELECT id, SUM(sales) FROM data GROUP BY id",
                sourceFile,
                schema);

        assertThat(format).isEqualTo(ResultTransportFormat.QUERY_RESULT_JSON);
    }

    @Test
    void forcedJsonSkipsEstimation() {
        ResultTransportStrategyService service = service("json");

        ResultTransportFormat format = service.choose(
                "SELECT id, SUM(sales) FROM data GROUP BY id",
                sourceFile,
                schema);

        assertThat(format).isEqualTo(ResultTransportFormat.QUERY_RESULT_JSON);
        verify(estimator, never()).estimate(any(), any(), any(), anyInt());
    }

    @Test
    void forcedArrowSkipsEstimation() {
        ResultTransportStrategyService service = service("arrow");

        ResultTransportFormat format = service.choose(
                "SELECT COUNT(*) FROM data",
                sourceFile,
                schema);

        assertThat(format).isEqualTo(ResultTransportFormat.ARROW_IPC_STREAM);
        verify(estimator, never()).estimate(any(), any(), any(), anyInt());
    }

    private ResultTransportStrategyService service(String configuredTransport) {
        return new ResultTransportStrategyService(
                estimator,
                configuredTransport,
                10_000,
                0.25,
                1_000,
                "ARROW_IPC_STREAM");
    }
}
