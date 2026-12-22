package com.amazon.aws.trayapp.source.query;

import com.amazon.aws.trayapp.source.query.dto.PlanningRequest;
import com.amazon.aws.trayapp.source.query.dto.PlanningResult;
import com.amazon.aws.trayapp.source.query.exception.NonParallelizableException;
import com.amazon.aws.trayapp.source.query.validation.QueryValidatorService;
import com.amazon.aws.trayapp.source.schema.ColumnDefinition;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A query either returns exactly what DuckDB returns for it, or is rejected.
 * It must never be accepted and then answered as if a part of it was not there.
 */
class QueryPlannerSameResultTest {

    private static final CsvSchema SCHEMA = new CsvSchema(List.of(
            new ColumnDefinition("id", "INTEGER"),
            new ColumnDefinition("category", "VARCHAR"),
            new ColumnDefinition("value", "DOUBLE"),
            new ColumnDefinition("quantity", "INTEGER"),
            new ColumnDefinition("unit price", "DOUBLE")));

    /** The categories have different sizes, and value has NULLs. */
    private static final String CREATE_DATA = """
            CREATE TABLE data AS
            SELECT i::INTEGER AS id,
                   'cat' || ((i * 7) % 5) AS category,
                   CASE WHEN i % 11 = 0 THEN NULL ELSE ((i * 37) % 23) / 2.0 END::DOUBLE AS "value",
                   ((i * i) % 6)::INTEGER AS quantity,
                   (i % 9) / 4.0::DOUBLE AS "unit price"
            FROM range(1, 61) t(i)
            WHERE i % 5 <> 3 OR i % 2 = 0
            """;

    @ParameterizedTest
    @ValueSource(strings = {
            // sorting by an aggregate
            "SELECT category, COUNT(*) AS c FROM data GROUP BY category ORDER BY COUNT(*) DESC, category",
            "SELECT category, SUM(value) AS s FROM data GROUP BY category ORDER BY sum(value) DESC",
            "SELECT category, AVG(value) AS a FROM data GROUP BY category ORDER BY AVG(value)",
            "SELECT category, AVG(value) AS a FROM data GROUP BY category ORDER BY a DESC",
            "SELECT category, COUNT(*) FROM data GROUP BY category ORDER BY 2 DESC, 1",
            // select items stay in their order and keep their names
            "SELECT COUNT(*) AS c, category FROM data GROUP BY category ORDER BY 1, 2",
            "SELECT COUNT(*) AS c FROM data GROUP BY category",
            "SELECT category AS cat, COUNT(*) AS c FROM data GROUP BY category ORDER BY cat",
            "SELECT category, quantity, COUNT(*) AS c FROM data GROUP BY quantity, category",
            "SELECT category, 1 AS one, COUNT(*) AS c FROM data GROUP BY category",
            "SELECT category, UPPER(category) AS u, COUNT(*) AS c FROM data GROUP BY category",
            "SELECT category || 'x' AS k, COUNT(*) AS c FROM data GROUP BY category",
            // partial columns that would get the same name
            "SELECT SUM(value * quantity), SUM(value + quantity) FROM data",
            "SELECT AVG(value) AS a, SUM(id) AS a_sum, COUNT(*) AS a_count FROM data",
            "SELECT quantity AS a, SUM(id) AS quantity FROM data GROUP BY quantity",
            // names that need quotes
            "SELECT category, AVG(\"unit price\") AS \"avg_unit price\" FROM data GROUP BY category"
                    + " ORDER BY \"avg_unit price\", category",
            "SELECT SUM(\"unit price\") FROM data",
            "SELECT SUM(value) AS \"select\" FROM data",
            // grouping without an aggregate
            "SELECT category FROM data GROUP BY category, quantity",
            "SELECT category AS cat FROM data GROUP BY category",
            "SELECT DISTINCT category FROM data GROUP BY category, quantity",
            "SELECT DISTINCT COUNT(*) AS c FROM data GROUP BY category",
            // sorting by something that was selected under another name
            "SELECT id, value AS v FROM data ORDER BY value, id",
            "SELECT id, value * 2 AS v FROM data ORDER BY value * 2, id",
            "SELECT id AS quantity, quantity AS id FROM data ORDER BY quantity",
            "SELECT * FROM data ORDER BY value * 2 DESC NULLS LAST, id",
            // table names
            "SELECT d.category, COUNT(*) AS c FROM data d WHERE d.id > 3 GROUP BY d.category ORDER BY d.category",
            "SELECT data.id FROM data ORDER BY data.id",
            // text that only looks like an aggregate
            "SELECT id, 'sum(x)' AS t FROM data"
    })
    void givesTheSameResultAsDuckDb(String sql) throws Exception {
        for (boolean presorting : new boolean[]{false, true}) {
            PlanningResult plan = planner(presorting).plan(new PlanningRequest(sql, SCHEMA));

            for (int chunks : new int[]{1, 3}) {
                try (Connection conn = DriverManager.getConnection("jdbc:duckdb:");
                     Statement stmt = conn.createStatement()) {
                    stmt.execute(CREATE_DATA);
                    List<List<Object>> expected = rows(stmt, sql);
                    List<List<Object>> actual = runPlan(stmt, plan, chunks);

                    if (!sql.contains("ORDER BY")) {
                        sort(expected);
                        sort(actual);
                    }
                    assertThat(actual).as("%d chunk(s): %s", chunks, plan).isEqualTo(expected);
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // aggregates that cannot be merged from partial results
            "SELECT COUNT(DISTINCT category) FROM data",
            "SELECT category, SUM(DISTINCT quantity) AS s FROM data GROUP BY category",
            "SELECT AVG(DISTINCT quantity) FROM data",
            "SELECT COUNT(*) FILTER (WHERE quantity > 2) FROM data",
            "SELECT MEDIAN(value) FROM data",
            "SELECT STRING_AGG(category) FROM data",
            "SELECT GROUP_CONCAT(category) FROM data",
            "SELECT geomean(id) FROM data",
            "SELECT MIN(value, 3) FROM data",
            "SELECT MAX(COLUMNS('id|quantity')) FROM data",
            // aggregates inside another expression
            "SELECT ROUND(SUM(value)) FROM data",
            "SELECT -SUM(quantity) FROM data",
            "SELECT (SUM(quantity)) FROM data",
            "SELECT SUM(quantity)::BIGINT FROM data",
            "SELECT CASE WHEN COUNT(*) > 5 THEN 1 ELSE 0 END FROM data",
            "SELECT TRIM(CAST(SUM(id) AS VARCHAR)) FROM data",
            // clauses
            "SELECT data.id FROM data JOIN data AS b ON data.id = b.quantity",
            "SELECT COUNT(*) FROM data, data AS b",
            "WITH x AS (SELECT * FROM data WHERE id < 5) SELECT COUNT(*) FROM data",
            "SELECT id FROM data ORDER BY id FETCH FIRST 5 ROWS ONLY",
            "SELECT id FROM data QUALIFY row_number() OVER (ORDER BY id) <= 3",
            "SELECT DISTINCT ON (category) category, id FROM data GROUP BY category, id",
            "SELECT category, quantity, COUNT(*) FROM data GROUP BY GROUPING SETS ((category), (quantity))",
            "SELECT id FROM data WHERE EXISTS (SELECT 1 FROM data b WHERE b.id > 5)",
            "SELECT id FROM data WHERE id IN (1, (SELECT 4))",
            "SELECT id FROM (VALUES (1)) data(id)",
            "SELECT 1 AS id",
            // names the combine query would not know
            "SELECT category AS cat, COUNT(*) FROM data GROUP BY cat",
            "SELECT id FROM data ORDER BY value",
            "SELECT category FROM data GROUP BY category ORDER BY COUNT(*)",
            "SELECT *, COUNT(*) FROM data GROUP BY id, category, value, quantity, \"unit price\""
    })
    void rejectsWhatItCannotAnswerCorrectly(String sql) {
        assertThatThrownBy(() -> planner(false).plan(new PlanningRequest(sql, SCHEMA)))
                .isInstanceOf(NonParallelizableException.class);
    }

    private static QueryPlannerService planner(boolean presorting) {
        return new QueryPlannerService(new QueryValidatorService(), new AggregationRewriter(), presorting);
    }

    private static List<List<Object>> runPlan(Statement stmt, PlanningResult plan, int chunks) throws SQLException {
        for (int chunk = 0; chunk < chunks; chunk++) {
            stmt.execute("CREATE OR REPLACE TEMP VIEW input_table AS SELECT * FROM data WHERE id % "
                    + chunks + " = " + chunk);
            stmt.execute((chunk == 0 ? "CREATE TABLE partial_results AS " : "INSERT INTO partial_results ")
                    + plan.perChunkSql());
        }
        return rows(stmt, plan.combineSql());
    }

    private static List<List<Object>> rows(Statement stmt, String sql) throws SQLException {
        List<List<Object>> rows = new ArrayList<>();
        try (ResultSet rs = stmt.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                List<Object> row = new ArrayList<>();
                for (int i = 1; i <= columns; i++) {
                    Object value = rs.getObject(i);
                    row.add(value instanceof Number number ? String.format("%.6f", number.doubleValue()) : value);
                }
                rows.add(row);
            }
        }
        return rows;
    }

    private static void sort(List<List<Object>> rows) {
        Collections.sort(rows, (a, b) -> a.toString().compareTo(b.toString()));
    }
}
