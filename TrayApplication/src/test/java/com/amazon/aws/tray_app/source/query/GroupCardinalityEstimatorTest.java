package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GroupCardinalityEstimatorTest {

    @TempDir
    Path tempDir;

    @Test
    void estimatesLowCardinalityGroupBy() throws Exception {
        Path csv = writeCsvWithRepeatedRegions();
        GroupCardinalityEstimator estimator = new GroupCardinalityEstimator();

        GroupCardinalityEstimate estimate = estimator.estimate(
                csv,
                schema(),
                query("SELECT region, SUM(sales) FROM data GROUP BY region"),
                100);

        assertThat(estimate.uncertain()).isFalse();
        assertThat(estimate.sampleRows()).isEqualTo(100);
        assertThat(estimate.sampleGroups()).isEqualTo(2);
        assertThat(estimate.uniqueRatio()).isLessThan(0.1);
    }

    @Test
    void estimatesHighCardinalityGroupBy() throws Exception {
        Path csv = writeCsvWithRepeatedRegions();
        GroupCardinalityEstimator estimator = new GroupCardinalityEstimator();

        GroupCardinalityEstimate estimate = estimator.estimate(
                csv,
                schema(),
                query("SELECT id, SUM(sales) FROM data GROUP BY id"),
                100);

        assertThat(estimate.uncertain()).isFalse();
        assertThat(estimate.sampleRows()).isEqualTo(100);
        assertThat(estimate.sampleGroups()).isEqualTo(100);
        assertThat(estimate.uniqueRatio()).isEqualTo(1);
    }

    @Test
    void appliesWhereBeforeSampling() throws Exception {
        Path csv = writeCsvWithRepeatedRegions();
        GroupCardinalityEstimator estimator = new GroupCardinalityEstimator();

        GroupCardinalityEstimate estimate = estimator.estimate(
                csv,
                schema(),
                query("""
                        SELECT region, SUM(sales)
                        FROM data
                        WHERE region = 'north'
                        GROUP BY region
                        """),
                100);

        assertThat(estimate.uncertain()).isFalse();
        assertThat(estimate.sampleRows()).isEqualTo(50);
        assertThat(estimate.sampleGroups()).isEqualTo(1);
    }

    private Path writeCsvWithRepeatedRegions() throws Exception {
        Path csv = tempDir.resolve("source.csv");
        StringBuilder rows = new StringBuilder("id,region,sales,profit\n");
        for (int i = 1; i <= 100; i++) {
            String region = i <= 50 ? "north" : "south";
            rows.append(i)
                    .append(',')
                    .append(region)
                    .append(',')
                    .append(i * 10)
                    .append(',')
                    .append(i)
                    .append('\n');
        }
        Files.writeString(csv, rows.toString());
        return csv;
    }

    private CsvSchema schema() {
        return new CsvSchema(List.of(
                new ColumnDefinition("id", "INTEGER"),
                new ColumnDefinition("region", "VARCHAR"),
                new ColumnDefinition("sales", "DOUBLE"),
                new ColumnDefinition("profit", "DOUBLE")));
    }

    private PlainSelect query(String sql) throws Exception {
        return ((Select) CCJSqlParserUtil.parse(sql)).getPlainSelect();
    }
}
