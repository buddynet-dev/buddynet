package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.query.exception.NonParallelizableException;
import com.amazon.aws.tray_app.source.query.validation.QueryValidatorService;
import net.jqwik.api.*;
import net.jqwik.api.constraints.IntRange;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.*;

/**
 * Property-based tests for {@link QueryValidatorService}: SQL syntax checks,
 * schema/column validation, and rejection of constructs that can't be safely
 * split across distributed workers (LIMIT/OFFSET, window functions, DISTINCT
 * without GROUP BY, subqueries, HAVING, and non-column GROUP BY expressions).
 */
class QueryValidatorServicePropertyTest {

    private final QueryValidatorService validator = new QueryValidatorService();

    @Property
    void invalidSqlSyntaxIsRejected(
            @ForAll("invalidSqlQueries") String invalidSql,
            @ForAll("validSchema") CsvSchema schema) {

        assertThatThrownBy(() -> validator.validate(invalidSql, schema))
                .isInstanceOf(InvalidSqlException.class)
                .hasMessageContaining("SQL syntax error");
    }

    @Provide
    Arbitrary<String> invalidSqlQueries() {
        return Arbitraries.oneOf(
                Arbitraries.just("SELECT col1, col2"),
                Arbitraries.just("SELECT * FROM data WHERE (col1 > 5"),
                Arbitraries.just("col1, col2 FROM data"),
                Arbitraries.just("SELECT col1, col2, FROM data"),
                Arbitraries.just("SELECT COUNT FROM data"),
                Arbitraries.just("SELECT * FROM data WHERE col1 = 'value"),
                Arbitraries.just("SELECT * FROM data WHERE col1 = = 5"),
                Arbitraries.just("SELECT INVALID_FUNC() FROM data")
        );
    }

    // DuckDB's EXPLAIN-based syntax/binder check runs before our own schema
    // check, so an unresolvable column is always caught there first and
    // surfaces as InvalidSqlException, never SchemaValidationException -
    // confirmed by direct probing of the real validator, not assumed.
    @Property
    void invalidColumnInSelectIsRejectedAsInvalidSql(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("invalidColumnName") String invalidColumn) {

        Assume.that(!schema.hasColumn(invalidColumn));

        String sql = String.format("SELECT %s FROM data", invalidColumn);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(InvalidSqlException.class)
                .hasMessageContaining(invalidColumn);
    }

    @Property
    void invalidColumnInWhereIsRejectedAsInvalidSql(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("invalidColumnName") String invalidColumn) {

        Assume.that(!schema.hasColumn(invalidColumn));

        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT %s FROM data WHERE %s > 10", validColumn, invalidColumn);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(InvalidSqlException.class)
                .hasMessageContaining(invalidColumn);
    }

    @Provide
    Arbitrary<String> invalidColumnName() {
        return Arbitraries.strings()
                .alpha()
                .ofMinLength(1)
                .ofMaxLength(20)
                .map(s -> "invalid_" + s);
    }

    @Property
    void limitClauseIsRejected(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll @IntRange(min = 1, max = 1000) int limitValue) {

        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT %s FROM data LIMIT %d", validColumn, limitValue);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("LIMIT")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Property
    void offsetClauseIsRejected(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll @IntRange(min = 0, max = 1000) int offsetValue) {

        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT %s FROM data OFFSET %d", validColumn, offsetValue);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("OFFSET")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Property
    void limitWithOffsetIsRejected(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll @IntRange(min = 1, max = 100) int limitValue,
            @ForAll @IntRange(min = 0, max = 100) int offsetValue) {

        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT %s FROM data LIMIT %d OFFSET %d",
                validColumn, limitValue, offsetValue);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageMatching(".*(?:LIMIT|OFFSET).*not supported.*");
    }

    @Property
    void rowNumberWindowFunctionIsRejected(@ForAll("validSchema") CsvSchema schema) {
        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT %s, ROW_NUMBER() OVER (ORDER BY %s) FROM data",
                validColumn, validColumn);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Window functions")
                .hasMessageContaining("OVER")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Property
    void rankWindowFunctionWithPartitionByIsRejected(@ForAll("validSchema") CsvSchema schema) {
        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT %s, RANK() OVER (PARTITION BY %s ORDER BY %s) FROM data",
                validColumn, validColumn, validColumn);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Window functions")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Property
    void otherWindowFunctionsAreRejected(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("windowFunction") String windowFunc) {

        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT %s, %s(%s) OVER (ORDER BY %s) FROM data",
                validColumn, windowFunc, validColumn, validColumn);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Window functions")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Provide
    Arbitrary<String> windowFunction() {
        return Arbitraries.of("LAG", "LEAD", "FIRST_VALUE", "LAST_VALUE", "NTH_VALUE");
    }

    @Property
    void distinctWithoutGroupByIsRejected(@ForAll("validSchema") CsvSchema schema) {
        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT DISTINCT %s FROM data", validColumn);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("DISTINCT")
                .hasMessageContaining("GROUP BY")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Property
    void distinctWithMultipleColumnsWithoutGroupByIsRejected(
            @ForAll("validSchemaWithMultipleColumns") CsvSchema schema) {

        List<String> columns = schema.columns().stream()
                .map(ColumnDefinition::name)
                .limit(2)
                .collect(Collectors.toList());

        String sql = String.format("SELECT DISTINCT %s FROM data", String.join(", ", columns));

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("DISTINCT")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Property
    void distinctWithWhereButWithoutGroupByIsRejected(@ForAll("validSchema") CsvSchema schema) {
        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT DISTINCT %s FROM data WHERE %s > 10",
                validColumn, validColumn);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("DISTINCT")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Property
    void subqueryInFromIsRejected(@ForAll("validSchema") CsvSchema schema) {
        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT * FROM (SELECT %s FROM data) AS subquery", validColumn);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Subqueries")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Property
    void subqueryInWhereIsRejected(@ForAll("validSchema") CsvSchema schema) {
        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT %s FROM data WHERE %s IN (SELECT %s FROM data WHERE %s > 10)",
                validColumn, validColumn, validColumn, validColumn);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Subqueries")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Property
    void subqueryInSelectIsRejected(@ForAll("validSchema") CsvSchema schema) {
        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT %s, (SELECT COUNT(*) FROM data) AS cnt FROM data",
                validColumn);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Subqueries")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Property
    void nullOrEmptySqlIsRejected(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("nullOrEmptyString") String sql) {

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(InvalidSqlException.class)
                .hasMessageContaining("cannot be null or empty");
    }

    @Provide
    Arbitrary<String> nullOrEmptyString() {
        return Arbitraries.oneOf(
                Arbitraries.just((String) null),
                Arbitraries.just(""),
                Arbitraries.just("   "),
                Arbitraries.just("\t"),
                Arbitraries.just("\n")
        );
    }

    @Property
    void nonSelectStatementsAreRejected(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("nonSelectStatement") String sql) {

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Only SELECT queries are supported");
    }

    @Provide
    Arbitrary<String> nonSelectStatement() {
        return Arbitraries.of(
                "INSERT INTO data VALUES (1, 2, 3)",
                "UPDATE data SET col1 = 5",
                "DELETE FROM data WHERE col1 > 10",
                "CREATE TABLE test (id INTEGER)",
                "DROP TABLE data"
        );
    }

    @Property
    void havingClauseIsRejected(@ForAll("validSchema") CsvSchema schema) {
        Assume.that(!schema.columns().isEmpty());
        String col1 = schema.columns().getFirst().name();

        String sql = String.format("""
            SELECT %s, COUNT(*)
            FROM data
            GROUP BY %s
            HAVING COUNT(*) > 5
            """, col1, col1);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("not supported");
    }

    // GROUP BY on anything other than a plain column reference is rejected,
    // regardless of which non-column shape it is (function call, arithmetic,
    // positional index, or a mix of a plain column and a non-column
    // expression) - one rule, exercised across its different SQL shapes.
    @Property
    void groupByOnNonColumnExpressionIsRejected(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("nonColumnGroupBySql") java.util.function.BiFunction<String, String, String> sqlTemplate) {

        Assume.that(schema.columns().size() >= 2);
        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();

        String sql = sqlTemplate.apply(col1, col2);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("GROUP BY is only supported on column references");
    }

    @Provide
    Arbitrary<java.util.function.BiFunction<String, String, String>> nonColumnGroupBySql() {
        return Arbitraries.of(
                (java.util.function.BiFunction<String, String, String>) (c1, c2) -> String.format("""
                        SELECT YEAR(%s), COUNT(*) FROM data GROUP BY YEAR(%s)
                        """, c1, c1),
                (c1, c2) -> String.format("""
                        SELECT %s * 12 FROM data GROUP BY %s * 12
                        """, c1, c1),
                (c1, c2) -> String.format("""
                        SELECT %s, COUNT(*) FROM data GROUP BY 1
                        """, c1),
                (c1, c2) -> String.format("""
                        SELECT %s, YEAR(%s), COUNT(*) FROM data GROUP BY %s, YEAR(%s)
                        """, c1, c2, c1, c2)
        );
    }

    @Property
    void plainColumnGroupByIsAllowed(@ForAll("validSchema") CsvSchema schema) {
        Assume.that(schema.columns().size() >= 2);

        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();

        String sql = String.format("""
                SELECT %s, %s, COUNT(*)
                FROM data
                GROUP BY %s, %s
                """, col1, col2, col1, col2);

        assertThatCode(() -> validator.validate(sql, schema)).doesNotThrowAnyException();
    }

    @Provide
    Arbitrary<CsvSchema> validSchema() {
        return Arbitraries.integers().between(1, 5).flatMap(numColumns -> {
            List<ColumnDefinition> columns = new ArrayList<>();
            for (int i = 0; i < numColumns; i++) {
                columns.add(new ColumnDefinition("col" + i, "INTEGER"));
            }
            return Arbitraries.just(new CsvSchema(columns));
        });
    }

    @Provide
    Arbitrary<CsvSchema> validSchemaWithMultipleColumns() {
        return Arbitraries.integers().between(2, 10).flatMap(numColumns -> {
            List<ColumnDefinition> columns = new ArrayList<>();
            for (int i = 0; i < numColumns; i++) {
                String type = i % 2 == 0 ? "INTEGER" : "VARCHAR";
                columns.add(new ColumnDefinition("col" + i, type));
            }
            return Arbitraries.just(new CsvSchema(columns));
        });
    }
}
