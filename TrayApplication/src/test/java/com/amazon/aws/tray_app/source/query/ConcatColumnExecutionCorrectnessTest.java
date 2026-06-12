package com.amazon.aws.tray_app.source.query;

import net.jqwik.api.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * Property-based test for concat column execution correctness (model-based).
 *
 * Feature: concat-column-step, Property 8: Execution round-trip correctness
 *
 * Generates small string datasets, executes CONCAT_WS SQL via DuckDB,
 * and compares results to direct concatenation computed in Java (NULLs skipped).
 *
 * Validates: Requirements 3.4
 */
class ConcatColumnExecutionCorrectnessTest {

    // ========== Property 8: Execution round-trip correctness ==========

    @Property(tries = 100)
    @Label("Feature: concat-column-step, Property 8: CONCAT_WS produces correct concatenation")
    void concatWsProducesCorrectResult(
            @ForAll("stringDataset") StringDataset dataset) throws SQLException {

        String sql = "SELECT *, CONCAT_WS(' ', \"col_a\", \"col_b\") AS \"concat_result\" FROM data";

        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createAndPopulateTable(conn, dataset, 2);

            List<String> actualResults = executeAndExtractConcat(conn, sql);

            List<String> expectedResults = dataset.rows.stream()
                    .map(row -> concatWsModel(" ", row.values().get(0), row.values().get(1)))
                    .toList();

            assertThat(actualResults).hasSize(expectedResults.size());
            for (int i = 0; i < expectedResults.size(); i++) {
                assertThat(actualResults.get(i))
                        .as("Row %d: CONCAT_WS(' ', %s, %s)", i,
                                dataset.rows.get(i).values().get(0),
                                dataset.rows.get(i).values().get(1))
                        .isEqualTo(expectedResults.get(i));
            }
        }
    }

    @Property(tries = 100)
    @Label("Feature: concat-column-step, Property 8b: CONCAT_WS skips NULLs")
    void concatWsSkipsNulls(
            @ForAll("datasetWithNulls") StringDataset dataset) throws SQLException {

        String sql = "SELECT *, CONCAT_WS(' ', \"col_a\", \"col_b\") AS \"concat_result\" FROM data";

        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createAndPopulateTable(conn, dataset, 2);

            List<String> actualResults = executeAndExtractConcat(conn, sql);

            List<String> expectedResults = dataset.rows.stream()
                    .map(row -> concatWsModel(" ", row.values().get(0), row.values().get(1)))
                    .toList();

            assertThat(actualResults).hasSize(expectedResults.size());
            for (int i = 0; i < expectedResults.size(); i++) {
                assertThat(actualResults.get(i))
                        .as("Row %d with NULLs: CONCAT_WS(' ', %s, %s)", i,
                                dataset.rows.get(i).values().get(0),
                                dataset.rows.get(i).values().get(1))
                        .isEqualTo(expectedResults.get(i));
            }
        }
    }

    @Property(tries = 100)
    @Label("Feature: concat-column-step, Property 8c: CONCAT_WS with multiple columns")
    void concatWsMultipleColumns(
            @ForAll("threeColumnDataset") StringDataset dataset) throws SQLException {

        String sql = "SELECT *, CONCAT_WS(' ', \"col_a\", \"col_b\", \"col_c\") AS \"concat_result\" FROM data";

        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createAndPopulateTable(conn, dataset, 3);

            List<String> actualResults = executeAndExtractConcat(conn, sql);

            List<String> expectedResults = dataset.rows.stream()
                    .map(row -> concatWsModel(" ",
                            row.values().get(0), row.values().get(1), row.values().get(2)))
                    .toList();

            assertThat(actualResults).hasSize(expectedResults.size());
            for (int i = 0; i < expectedResults.size(); i++) {
                assertThat(actualResults.get(i))
                        .as("Row %d: CONCAT_WS(' ', %s, %s, %s)", i,
                                dataset.rows.get(i).values().get(0),
                                dataset.rows.get(i).values().get(1),
                                dataset.rows.get(i).values().get(2))
                        .isEqualTo(expectedResults.get(i));
            }
        }
    }

    @Property(tries = 100)
    @Label("Feature: concat-column-step, Property 8d: CONCAT_WS preserves original columns")
    void concatWsPreservesOriginalColumns(
            @ForAll("stringDataset") StringDataset dataset) throws SQLException {

        String sql = "SELECT *, CONCAT_WS(' ', \"col_a\", \"col_b\") AS \"concat_result\" FROM data";

        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createAndPopulateTable(conn, dataset, 2);

            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(sql)) {

                ResultSetMetaData meta = rs.getMetaData();
                assertThat(meta.getColumnCount()).isEqualTo(3);
                assertThat(meta.getColumnName(1)).isEqualToIgnoringCase("col_a");
                assertThat(meta.getColumnName(2)).isEqualToIgnoringCase("col_b");
                assertThat(meta.getColumnName(3)).isEqualToIgnoringCase("concat_result");

                int rowIdx = 0;
                while (rs.next()) {
                    StringRow expectedRow = dataset.rows.get(rowIdx);
                    String expectedA = expectedRow.values().get(0);
                    String expectedB = expectedRow.values().get(1);

                    if (expectedA == null) {
                        assertThat(rs.getString(1)).isNull();
                    } else {
                        assertThat(rs.getString(1)).isEqualTo(expectedA);
                    }
                    if (expectedB == null) {
                        assertThat(rs.getString(2)).isNull();
                    } else {
                        assertThat(rs.getString(2)).isEqualTo(expectedB);
                    }
                    rowIdx++;
                }
                assertThat(rowIdx).isEqualTo(dataset.rows.size());
            }
        }
    }

    // ========== Model ==========

    /**
     * Java model of CONCAT_WS behavior: concatenate non-null values with separator.
     * If all values are NULL, returns empty string (DuckDB CONCAT_WS behavior).
     */
    private String concatWsModel(String separator, String... values) {
        List<String> nonNulls = new ArrayList<>();
        for (String v : values) {
            if (v != null) {
                nonNulls.add(v);
            }
        }
        return String.join(separator, nonNulls);
    }

    // ========== Helpers ==========

    private void createAndPopulateTable(Connection conn, StringDataset dataset, int numColumns)
            throws SQLException {
        StringBuilder createSql = new StringBuilder("CREATE TEMP TABLE data (");
        for (int c = 0; c < numColumns; c++) {
            if (c > 0) createSql.append(", ");
            createSql.append("col_").append((char) ('a' + c)).append(" VARCHAR");
        }
        createSql.append(")");

        try (Statement stmt = conn.createStatement()) {
            stmt.execute(createSql.toString());
        }

        if (!dataset.rows.isEmpty()) {
            StringBuilder insert = new StringBuilder("INSERT INTO data VALUES ");
            for (int i = 0; i < dataset.rows.size(); i++) {
                if (i > 0) insert.append(", ");
                insert.append("(");
                StringRow row = dataset.rows.get(i);
                for (int c = 0; c < numColumns; c++) {
                    if (c > 0) insert.append(", ");
                    String val = row.values().get(c);
                    if (val == null) {
                        insert.append("NULL");
                    } else {
                        insert.append("'").append(val.replace("'", "''")).append("'");
                    }
                }
                insert.append(")");
            }
            try (Statement stmt = conn.createStatement()) {
                stmt.execute(insert.toString());
            }
        }
    }

    private List<String> executeAndExtractConcat(Connection conn, String sql) throws SQLException {
        List<String> results = new ArrayList<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            int concatCol = rs.getMetaData().getColumnCount(); // last column
            while (rs.next()) {
                results.add(rs.getString(concatCol));
            }
        }
        return results;
    }

    // ========== Data classes ==========

    record StringRow(List<String> values) {}

    record StringDataset(List<StringRow> rows) {}

    // ========== Providers ==========

    @Provide
    Arbitrary<StringDataset> stringDataset() {
        Arbitrary<StringRow> rowArb = Arbitraries.strings()
                .alpha().ofMinLength(1).ofMaxLength(10)
                .list().ofSize(2)
                .map(StringRow::new);

        return rowArb.list().ofMinSize(1).ofMaxSize(20).map(StringDataset::new);
    }

    @Provide
    Arbitrary<StringDataset> datasetWithNulls() {
        // Each value is either a string or null
        Arbitrary<String> nullableString = Arbitraries.oneOf(
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(10),
                Arbitraries.just(null)
        );

        Arbitrary<StringRow> rowArb = Combinators.combine(nullableString, nullableString)
                .as((a, b) -> new StringRow(Arrays.asList(a, b)));

        // Ensure at least one row has a NULL
        Arbitrary<StringRow> nullRow = Arbitraries.strings()
                .alpha().ofMinLength(1).ofMaxLength(10)
                .map(s -> new StringRow(Arrays.asList(s, null)));

        return Combinators.combine(
                rowArb.list().ofMinSize(0).ofMaxSize(15),
                nullRow.list().ofMinSize(1).ofMaxSize(5)
        ).as((normals, nulls) -> {
            List<StringRow> all = new ArrayList<>(normals);
            all.addAll(nulls);
            return new StringDataset(all);
        });
    }

    @Provide
    Arbitrary<StringDataset> threeColumnDataset() {
        Arbitrary<String> nullableString = Arbitraries.oneOf(
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(8),
                Arbitraries.just(null)
        );

        Arbitrary<StringRow> rowArb = Combinators.combine(nullableString, nullableString, nullableString)
                .as((a, b, c) -> new StringRow(Arrays.asList(a, b, c)));

        return rowArb.list().ofMinSize(1).ofMaxSize(15).map(StringDataset::new);
    }
}
