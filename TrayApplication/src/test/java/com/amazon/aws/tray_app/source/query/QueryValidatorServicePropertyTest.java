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

import static org.assertj.core.api.Assertions.*;

/**
 * Property-based tests for {@link QueryValidatorService} - kept here only for
 * the checks that genuinely benefit from generated input: arbitrary invalid
 * column names, arbitrary LIMIT/OFFSET magnitudes, and the small enumerated
 * set of window functions / non-column GROUP BY shapes. Checks that exercise
 * exactly one fixed SQL shape (DISTINCT/subquery/HAVING rejection, null/empty
 * SQL, non-SELECT statements, generic syntax errors) moved to
 * {@link QueryValidatorServiceTest} as plain {@code @Test}/
 * {@code @ParameterizedTest} cases - generating schemas with a random column
 * count added nothing when the SQL shape itself never varied.
 */
class QueryValidatorServicePropertyTest {

    private final QueryValidatorService validator = new QueryValidatorService();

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
}
