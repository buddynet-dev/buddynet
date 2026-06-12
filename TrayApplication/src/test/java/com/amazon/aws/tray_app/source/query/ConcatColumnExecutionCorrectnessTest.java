package com.amazon.aws.tray_app.source.query;

import net.jqwik.api.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * Property-based test for concat column execution correctness (model-based).
 * Validates CONCAT_WS SQL against a Java model, including NULL handling.
 */
class ConcatColumnExecutionCorrectnessTest {

    @Property(tries = 150)
    @Label("CONCAT_WS produces correct concatenation, skipping NULLs")
    void concatWsProducesCorrectResult(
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
                        .as("Row %d: CONCAT_WS(' ', %s, %s)", i,
                                dataset.rows.get(i).values().get(0),
                                dataset.rows.get(i).values().get(1))
                        .isEqualTo(expectedResults.get(i));
            }
        }
    }

    private String concatWsModel(String separator, String... values) {
        List<String> nonNulls = new ArrayList<>();
        for (String v : values) {
            if (v != null) nonNulls.add(v);
        }
        return String.join(separator, nonNulls);
    }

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
            int concatCol = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                results.add(rs.getString(concatCol));
            }
        }
        return results;
    }

    record StringRow(List<String> values) {}
    record StringDataset(List<StringRow> rows) {}

    @Provide
    Arbitrary<StringDataset> datasetWithNulls() {
        Arbitrary<String> nullableString = Arbitraries.oneOf(
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(10),
                Arbitraries.just(null)
        );

        Arbitrary<StringRow> rowArb = Combinators.combine(nullableString, nullableString)
                .as((a, b) -> new StringRow(Arrays.asList(a, b)));

        Arbitrary<StringRow> nullRow = Arbitraries.strings()
                .alpha().ofMinLength(1).ofMaxLength(10)
                .map(s -> new StringRow(Arrays.asList(s, null)));

        return Combinators.combine(
                rowArb.list().ofMinSize(1).ofMaxSize(15),
                nullRow.list().ofMinSize(1).ofMaxSize(3)
        ).as((normals, nulls) -> {
            List<StringRow> all = new ArrayList<>(normals);
            all.addAll(nulls);
            return new StringDataset(all);
        });
    }
}
