package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.query.exception.NonParallelizableException;
import com.amazon.aws.tray_app.source.query.validation.QueryValidatorService;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import net.jqwik.api.*;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.NotEmpty;
import net.jqwik.api.constraints.Size;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.*;

/**
 * Property-based tests for QueryValidatorService.
 * 
 * Tests universal correctness properties:
 * - Property 1: Invalid SQL rejection
 * - Property 2: Invalid column reference detection
 * - Property 3: LIMIT/OFFSET rejection
 * - Property 4: Window function rejection
 * - Property 5: DISTINCT without GROUP BY rejection
 * - Property 6: Subquery rejection
 */
class QueryValidatorServicePropertyTest {
    
    private final QueryValidatorService validator = new QueryValidatorService();
    
    // ========== Property 1: Invalid SQL Rejection ==========
    
    @Property
    @Label("Property 1: Invalid SQL is rejected with InvalidSqlException")
    void invalidSqlIsRejected(
            @ForAll("invalidSqlQueries") String invalidSql,
            @ForAll("validSchema") CsvSchema schema) {
        
        assertThatThrownBy(() -> validator.validate(invalidSql, schema))
                .isInstanceOf(InvalidSqlException.class)
                .hasMessageContaining("SQL syntax error");
    }
    
    @Provide
    Arbitrary<String> invalidSqlQueries() {
        return Arbitraries.oneOf(
                // Missing FROM clause
                Arbitraries.just("SELECT col1, col2"),
                // Unclosed parenthesis
                Arbitraries.just("SELECT * FROM data WHERE (col1 > 5"),
                // Missing SELECT keyword
                Arbitraries.just("col1, col2 FROM data"),
                // Trailing comma
                Arbitraries.just("SELECT col1, col2, FROM data"),
                // Invalid aggregation syntax
                Arbitraries.just("SELECT COUNT FROM data"),
                // Mismatched quotes
                Arbitraries.just("SELECT * FROM data WHERE col1 = 'value"),
                // Invalid column expression
                Arbitraries.just("SELECT * FROM data WHERE col1 = = 5"),
                // Invalid function call
                Arbitraries.just("SELECT INVALID_FUNC() FROM data")
        );
    }
    
    // ========== Property 2: Invalid Column Reference Detection ==========
    
    @Property
    @Label("Property 2: Invalid column references are detected")
    void invalidColumnReferencesAreDetected(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("invalidColumnName") String invalidColumn) {
        
        // Ensure the invalid column is not in the schema
        Assume.that(!schema.hasColumn(invalidColumn));
        
        String sql = String.format("SELECT %s FROM data", invalidColumn);
        
        // DuckDB catches this during validation, so we expect InvalidSqlException
        // with a message about the column not being found
        assertThatThrownBy(() -> validator.validate(sql, schema))
                .satisfiesAnyOf(
                    // DuckDB validation catches it first
                    ex -> assertThat(ex)
                        .isInstanceOf(InvalidSqlException.class)
                        .hasMessageContaining(invalidColumn),
                    // Or our schema validation catches it
                    ex -> assertThat(ex)
                        .isInstanceOf(SchemaValidationException.class)
                        .hasMessageContaining(invalidColumn)
                );
    }
    
    @Property
    @Label("Property 2b: Invalid column in WHERE clause is detected")
    void invalidColumnInWhereIsDetected(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("invalidColumnName") String invalidColumn) {
        
        Assume.that(!schema.hasColumn(invalidColumn));
        
        // Use a valid column in SELECT but invalid in WHERE
        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT %s FROM data WHERE %s > 10", validColumn, invalidColumn);
        
        // DuckDB catches this during validation, so we expect InvalidSqlException
        // with a message about the column not being found
        assertThatThrownBy(() -> validator.validate(sql, schema))
                .satisfiesAnyOf(
                    // DuckDB validation catches it first
                    ex -> assertThat(ex)
                        .isInstanceOf(InvalidSqlException.class)
                        .hasMessageContaining(invalidColumn),
                    // Or our schema validation catches it
                    ex -> assertThat(ex)
                        .isInstanceOf(SchemaValidationException.class)
                        .hasMessageContaining(invalidColumn)
                );
    }
    
    @Provide
    Arbitrary<String> invalidColumnName() {
        return Arbitraries.strings()
                .alpha()
                .ofMinLength(1)
                .ofMaxLength(20)
                .map(s -> "invalid_" + s);
    }
    
    // ========== Property 3: LIMIT/OFFSET Rejection ==========
    
    @Property
    @Label("Property 3a: LIMIT clause is rejected")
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
    @Label("Property 3b: OFFSET clause is rejected")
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
    @Label("Property 3c: LIMIT with OFFSET is rejected")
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
    
    // ========== Property 4: Window Function Rejection ==========
    
    @Property
    @Label("Property 4a: ROW_NUMBER window function is rejected")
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
    @Label("Property 4b: RANK window function is rejected")
    void rankWindowFunctionIsRejected(@ForAll("validSchema") CsvSchema schema) {
        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT %s, RANK() OVER (PARTITION BY %s ORDER BY %s) FROM data", 
                validColumn, validColumn, validColumn);
        
        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Window functions")
                .hasMessageContaining("not supported in distributed mode");
    }
    
    @Property
    @Label("Property 4c: LAG/LEAD window functions are rejected")
    void lagLeadWindowFunctionsAreRejected(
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
    
    // ========== Property 5: DISTINCT without GROUP BY Rejection ==========
    
    @Property
    @Label("Property 5a: DISTINCT without GROUP BY is rejected")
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
    @Label("Property 5b: DISTINCT with multiple columns without GROUP BY is rejected")
    void distinctMultipleColumnsWithoutGroupByIsRejected(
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
    @Label("Property 5c: DISTINCT with WHERE but without GROUP BY is rejected")
    void distinctWithWhereWithoutGroupByIsRejected(@ForAll("validSchema") CsvSchema schema) {
        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT DISTINCT %s FROM data WHERE %s > 10", 
                validColumn, validColumn);
        
        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("DISTINCT")
                .hasMessageContaining("not supported in distributed mode");
    }
    
    // ========== Property 6: Subquery Rejection ==========
    
    @Property
    @Label("Property 6a: Subquery in FROM clause is rejected")
    void subqueryInFromIsRejected(@ForAll("validSchema") CsvSchema schema) {
        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT * FROM (SELECT %s FROM data) AS subquery", validColumn);
        
        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Subqueries")
                .hasMessageContaining("not supported in distributed mode");
    }
    
    @Property
    @Label("Property 6b: Subquery in WHERE clause is rejected")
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
    @Label("Property 6c: Subquery in SELECT clause is rejected")
    void subqueryInSelectIsRejected(@ForAll("validSchema") CsvSchema schema) {
        String validColumn = schema.columns().get(0).name();
        String sql = String.format("SELECT %s, (SELECT COUNT(*) FROM data) AS cnt FROM data", 
                validColumn);
        
        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Subqueries")
                .hasMessageContaining("not supported in distributed mode");
    }
    
    // ========== Additional Edge Cases ==========
    
    @Property
    @Label("Null or empty SQL is rejected")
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
    @Label("Non-SELECT statements are rejected")
    void nonSelectStatementsAreRejected(@ForAll("validSchema") CsvSchema schema) {
        List<String> nonSelectStatements = List.of(
                "INSERT INTO data VALUES (1, 2, 3)",
                "UPDATE data SET col1 = 5",
                "DELETE FROM data WHERE col1 > 10",
                "CREATE TABLE test (id INTEGER)",
                "DROP TABLE data"
        );
        
        for (String sql : nonSelectStatements) {
            assertThatThrownBy(() -> validator.validate(sql, schema))
                    .isInstanceOf(NonParallelizableException.class)
                    .hasMessageContaining("Only SELECT queries are supported");
        }
    }
    
    // ========== Schema Providers ==========
    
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

    @Property
    @Label("HAVING clauses are rejected.")
    void havingClausesAreRejected(@ForAll("validSchema") CsvSchema schema) {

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

    @Property
    @Label("GROUP BY on function expressions is rejected.")
    void groupByFunctionExpressionsAreRejected(@ForAll("validSchema") CsvSchema schema) {

        Assume.that(!schema.columns().isEmpty());
        String col1 = schema.columns().getFirst().name();
        String sql = String.format("""
            SELECT YEAR(%s), COUNT(*)
            FROM data
            GROUP BY YEAR(%s)
            """, col1, col1);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining(
                        "GROUP BY is only supported on column references"
                );
    }

    @Property
    @Label("GROUP BY arithmetic expressions are rejected")
    void groupByArithmeticExpressionsAreRejected(@ForAll("validSchema") CsvSchema schema) {

        Assume.that(!schema.columns().isEmpty());
        String col1 = schema.columns().getFirst().name();
        String sql = String.format("""
            SELECT %s * 12
            FROM data
            GROUP BY %s * 12
            """, col1, col1);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining(
                        "GROUP BY is only supported on column references"
                );
    }

    @Property
    @Label("GROUP BY positional references are rejected")
    void groupByPositionalReferencesAreRejected(@ForAll("validSchema") CsvSchema schema) {

        Assume.that(!schema.columns().isEmpty());
        String col1 = schema.columns().getFirst().name();
        String sql = String.format("""
            SELECT %s, COUNT(*)
            FROM data
            GROUP BY 1
            """, col1);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining(
                        "GROUP BY is only supported on column references"
                );
    }

    @Property
    @Label("Mixed GROUP BY column and expression queries are rejected")
    void mixedGroupByExpressionsAreRejected(@ForAll("validSchema") CsvSchema schema) {

        Assume.that(schema.columns().size() >= 2);
        String col1 = schema.columns().getFirst().name();
        String col2 = schema.columns().get(1).name();
        String sql = String.format("""
            SELECT %s, YEAR(%s), COUNT(*)
            FROM data
            GROUP BY %s, YEAR(%s)
            """, col1, col2, col1, col2);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining(
                        "GROUP BY is only supported on column references"
                );
    }

    @Property
    @Label("GROUP BY with plain column references is allowed")
    void plainColumnGroupByIsAllowed(@ForAll("validSchema") CsvSchema schema) {

        Assume.that(schema.columns().size() >= 2);

        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();

        String sql = String.format("""
                SELECT %s, %s, COUNT(*)
                FROM data
                GROUP BY %s, %s
                """, col1, col2, col1, col2);

        assertThatCode(() -> validator.validate(sql, schema))
                .doesNotThrowAnyException();
    }



}
