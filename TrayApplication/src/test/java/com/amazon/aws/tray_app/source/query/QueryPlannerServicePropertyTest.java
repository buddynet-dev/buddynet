package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.query.dto.PlanningRequest;
import com.amazon.aws.tray_app.source.query.dto.PlanningResult;
import com.amazon.aws.tray_app.source.query.validation.QueryValidatorService;
import net.jqwik.api.*;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * Property-based tests for {@link QueryPlannerService} covering identifier
 * and literal handling that neither the hand-written {@link QueryPlannerServiceTest}
 * nor {@link DistributedExecutionCorrectnessTest} exercise: column names that
 * need quoting (spaces, reserved words) and string literals containing quotes
 * in WHERE clauses. Both are verified by actually running the planner's
 * generated SQL against DuckDB and checking the real result, not by
 * string-matching the generated SQL text.
 *
 * <p>Structural properties (SELECT/GROUP BY/WHERE/ORDER BY placement,
 * aggregation independence, column ordering) are covered end-to-end by
 * {@link DistributedExecutionCorrectnessTest}'s execute-and-compare
 * properties and by {@link QueryPlannerServiceTest}'s hand-written examples -
 * duplicating them here as weaker SQL-substring assertions added no real
 * coverage. Error-message behavior for invalid SQL/unsupported constructs/
 * invalid columns is covered in {@link QueryValidatorServicePropertyTest},
 * which owns that validation.
 */
class QueryPlannerServicePropertyTest {

    private final QueryPlannerService planner = new QueryPlannerService(
            new QueryValidatorService(), new AggregationRewriter(), true);

    @Property
    void columnNeedingQuotingIsPlannedAndExecutesCorrectly(
            @ForAll("identifierNeedingQuoting") String columnName) throws Exception {

        CsvSchema schema = new CsvSchema(List.of(new ColumnDefinition(columnName, "INTEGER")));
        String sql = "SELECT \"" + columnName + "\" FROM data";
        PlanningResult result = planner.plan(new PlanningRequest(sql, schema));

        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createTableWithQuotedColumn(conn, "input_table", columnName);
            insertRow(conn, "input_table", columnName, 42);

            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(result.perChunkSql())) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(42);
                assertThat(rs.next()).isFalse();
            }
        }

        // This planner has no GROUP BY/aggregation here, so combine is a
        // trivial "SELECT * FROM partial_results" pass-through - confirm
        // that's actually what got generated, since that's the contract
        // the per-chunk result above relies on to reach the final output.
        assertThat(result.combineSql()).isEqualToIgnoringCase("SELECT * FROM partial_results");
    }

    @Provide
    Arbitrary<String> identifierNeedingQuoting() {
        return Arbitraries.of("column name", "select", "another col", "from", "order");
    }

    @Property
    void stringLiteralWithEmbeddedQuoteInWhereFiltersCorrectly(
            @ForAll("valueWithEmbeddedQuote") String matchingValue) throws Exception {

        CsvSchema schema = new CsvSchema(List.of(new ColumnDefinition("label", "VARCHAR")));
        String escapedLiteral = matchingValue.replace("'", "''");
        String sql = "SELECT label FROM data WHERE label = '" + escapedLiteral + "'";
        PlanningResult result = planner.plan(new PlanningRequest(sql, schema));

        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("CREATE TEMP TABLE input_table (label VARCHAR)");
            }
            insertLabel(conn, matchingValue);
            insertLabel(conn, "a value that should not match");

            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(result.perChunkSql())) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo(matchingValue);
                assertThat(rs.next()).isFalse();
            }
        }
    }

    @Provide
    Arbitrary<String> valueWithEmbeddedQuote() {
        return Arbitraries.of("it's working", "O'Brien", "''double leading''", "trailing'");
    }

    private void createTableWithQuotedColumn(Connection conn, String tableName, String columnName) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TEMP TABLE " + tableName + " (\"" + columnName.replace("\"", "\"\"") + "\" INTEGER)");
        }
    }

    private void insertRow(Connection conn, String tableName, String columnName, int value) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("INSERT INTO " + tableName + " (\"" + columnName.replace("\"", "\"\"") + "\") VALUES (" + value + ")");
        }
    }

    private void insertLabel(Connection conn, String value) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("INSERT INTO input_table (label) VALUES ('" + value.replace("'", "''") + "')");
        }
    }
}
