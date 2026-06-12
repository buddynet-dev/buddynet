package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import net.jqwik.api.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * Property-based test for computed column execution correctness (model-based).
 *
 * Feature: computed-column-step, Property 8: Execution correctness (model-based)
 *
 * Generates small numeric datasets, executes computed column SQL via DuckDB,
 * and compares results to direct arithmetic computed in Java.
 *
 * Validates: Requirements 3.4
 */
class ComputedColumnExecutionCorrectnessTest {

    private static final String[] OPERATORS = {"+", "-", "*", "/"};

    // ========== Property 8: Execution correctness (model-based) ==========

    @Property(tries = 100)
    @Label("Feature: computed-column-step, Property 8: Execution correctness for +,-,* operators")
    void computedColumnArithmeticIsCorrect(
            @ForAll("numericDataset") NumericDataset dataset,
            @ForAll("nonDivisionOperator") String operator) throws SQLException {

        String sql = String.format(
                "SELECT *, col_a %s col_b AS computed FROM data", operator);

        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createAndPopulateTable(conn, dataset);

            List<Double> actualResults = executeAndExtractComputed(conn, sql);

            // Model: compute expected values directly
            List<Double> expectedResults = dataset.rows.stream()
                    .map(row -> applyOperator(row.a(), row.b(), operator))
                    .toList();

            assertThat(actualResults).hasSize(expectedResults.size());
            for (int i = 0; i < expectedResults.size(); i++) {
                assertThat(actualResults.get(i))
                        .as("Row %d: %s %s %s", i, dataset.rows.get(i).a(), operator, dataset.rows.get(i).b())
                        .isCloseTo(expectedResults.get(i), within(0.0001));
            }
        }
    }

    @Property(tries = 100)
    @Label("Feature: computed-column-step, Property 8b: Division produces NULL for zero divisor")
    void divisionByZeroProducesNull(
            @ForAll("datasetWithZeroDivisor") NumericDataset dataset) throws SQLException {

        String sql = "SELECT *, col_a / NULLIF(col_b, 0) AS computed FROM data";

        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createAndPopulateTable(conn, dataset);

            List<Double> actualResults = executeAndExtractComputedNullable(conn, sql);

            for (int i = 0; i < dataset.rows.size(); i++) {
                NumericRow row = dataset.rows.get(i);
                Double actual = actualResults.get(i);

                if (row.b() == 0.0) {
                    assertThat(actual)
                            .as("Row %d: division by zero should produce NULL", i)
                            .isNull();
                } else {
                    assertThat(actual)
                            .as("Row %d: %s / %s", i, row.a(), row.b())
                            .isNotNull()
                            .isCloseTo(row.a() / row.b(), within(0.0001));
                }
            }
        }
    }

    @Property(tries = 100)
    @Label("Feature: computed-column-step, Property 8c: Computed column preserves original columns")
    void computedColumnPreservesOriginalColumns(
            @ForAll("numericDataset") NumericDataset dataset,
            @ForAll("operator") String operator) throws SQLException {

        String sql = String.format(
                "SELECT *, col_a %s col_b AS computed FROM data", operator);

        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createAndPopulateTable(conn, dataset);

            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(sql)) {

                ResultSetMetaData meta = rs.getMetaData();
                // Should have original 2 columns + computed column = 3
                assertThat(meta.getColumnCount()).isEqualTo(3);
                assertThat(meta.getColumnName(1)).isEqualToIgnoringCase("col_a");
                assertThat(meta.getColumnName(2)).isEqualToIgnoringCase("col_b");
                assertThat(meta.getColumnName(3)).isEqualToIgnoringCase("computed");

                int rowIdx = 0;
                while (rs.next()) {
                    NumericRow expectedRow = dataset.rows.get(rowIdx);
                    assertThat(rs.getDouble(1)).isCloseTo(expectedRow.a(), within(0.0001));
                    assertThat(rs.getDouble(2)).isCloseTo(expectedRow.b(), within(0.0001));
                    rowIdx++;
                }
                assertThat(rowIdx).isEqualTo(dataset.rows.size());
            }
        }
    }

    // ========== Helpers ==========

    private Double applyOperator(double a, double b, String operator) {
        return switch (operator) {
            case "+" -> a + b;
            case "-" -> a - b;
            case "*" -> a * b;
            case "/" -> b == 0 ? null : a / b;
            default -> throw new IllegalArgumentException("Unknown operator: " + operator);
        };
    }

    private void createAndPopulateTable(Connection conn, NumericDataset dataset) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TEMP TABLE data (col_a DOUBLE, col_b DOUBLE)");
        }

        if (!dataset.rows.isEmpty()) {
            StringBuilder insert = new StringBuilder("INSERT INTO data VALUES ");
            for (int i = 0; i < dataset.rows.size(); i++) {
                if (i > 0) insert.append(", ");
                NumericRow row = dataset.rows.get(i);
                insert.append("(").append(row.a()).append(", ").append(row.b()).append(")");
            }
            try (Statement stmt = conn.createStatement()) {
                stmt.execute(insert.toString());
            }
        }
    }

    private List<Double> executeAndExtractComputed(Connection conn, String sql) throws SQLException {
        List<Double> results = new ArrayList<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            int computedCol = rs.getMetaData().getColumnCount(); // last column
            while (rs.next()) {
                results.add(rs.getDouble(computedCol));
            }
        }
        return results;
    }

    private List<Double> executeAndExtractComputedNullable(Connection conn, String sql) throws SQLException {
        List<Double> results = new ArrayList<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            int computedCol = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                double val = rs.getDouble(computedCol);
                results.add(rs.wasNull() ? null : val);
            }
        }
        return results;
    }

    // ========== Data classes ==========

    record NumericRow(double a, double b) {}

    record NumericDataset(List<NumericRow> rows) {}

    // ========== Providers ==========

    @Provide
    Arbitrary<NumericDataset> numericDataset() {
        Arbitrary<NumericRow> rowArb = Combinators.combine(
                Arbitraries.doubles().between(-1000.0, 1000.0).ofScale(2),
                Arbitraries.doubles().between(-1000.0, 1000.0).ofScale(2)
                        .filter(b -> b != 0.0) // avoid zero for non-division tests
        ).as(NumericRow::new);

        return rowArb.list().ofMinSize(1).ofMaxSize(20).map(NumericDataset::new);
    }

    @Provide
    Arbitrary<NumericDataset> datasetWithZeroDivisor() {
        // Ensure at least one row has b=0
        Arbitrary<NumericRow> normalRow = Combinators.combine(
                Arbitraries.doubles().between(-1000.0, 1000.0).ofScale(2),
                Arbitraries.doubles().between(-1000.0, 1000.0).ofScale(2)
        ).as(NumericRow::new);

        Arbitrary<NumericRow> zeroRow = Arbitraries.doubles()
                .between(-1000.0, 1000.0).ofScale(2)
                .map(a -> new NumericRow(a, 0.0));

        return Combinators.combine(
                normalRow.list().ofMinSize(1).ofMaxSize(15),
                zeroRow.list().ofMinSize(1).ofMaxSize(5)
        ).as((normals, zeros) -> {
            List<NumericRow> all = new ArrayList<>(normals);
            all.addAll(zeros);
            return new NumericDataset(all);
        });
    }

    @Provide
    Arbitrary<String> operator() {
        return Arbitraries.of("+", "-", "*", "/");
    }

    @Provide
    Arbitrary<String> nonDivisionOperator() {
        return Arbitraries.of("+", "-", "*");
    }
}
