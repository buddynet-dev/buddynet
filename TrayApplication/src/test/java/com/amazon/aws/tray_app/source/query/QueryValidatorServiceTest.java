package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.query.exception.NonParallelizableException;
import com.amazon.aws.tray_app.source.query.validation.QueryValidatorService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * Tests for {@link QueryValidatorService}: SQL syntax checks and rejection of
 * constructs that can't be safely split across distributed workers (window
 * functions, DISTINCT without GROUP BY, subqueries, HAVING). Each case here
 * exercises exactly one fixed SQL shape - unlike
 * {@link QueryValidatorServicePropertyTest}'s remaining checks, generating a
 * random schema column count added nothing since the SQL shape itself never
 * varied, so these are plain {@code @Test}/{@code @ParameterizedTest} cases.
 */
class QueryValidatorServiceTest {

    private final QueryValidatorService validator = new QueryValidatorService();
    private final CsvSchema schema = new CsvSchema(List.of(
            new ColumnDefinition("col0", "INTEGER"),
            new ColumnDefinition("col1", "VARCHAR")));

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT col1, col2",
            "SELECT * FROM data WHERE (col1 > 5",
            "col1, col2 FROM data",
            "SELECT col1, col2, FROM data",
            "SELECT COUNT FROM data",
            "SELECT * FROM data WHERE col1 = 'value",
            "SELECT * FROM data WHERE col1 = = 5",
            "SELECT INVALID_FUNC() FROM data"
    })
    void invalidSqlSyntaxIsRejected(String invalidSql) {
        assertThatThrownBy(() -> validator.validate(invalidSql, schema))
                .isInstanceOf(InvalidSqlException.class)
                .hasMessageContaining("SQL syntax error");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t", "\n"})
    void nullOrEmptySqlIsRejected(String sql) {
        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(InvalidSqlException.class)
                .hasMessageContaining("cannot be null or empty");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "INSERT INTO data VALUES (1, 2, 3)",
            "UPDATE data SET col1 = 5",
            "DELETE FROM data WHERE col1 > 10",
            "CREATE TABLE test (id INTEGER)",
            "DROP TABLE data"
    })
    void nonSelectStatementsAreRejected(String sql) {
        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Only SELECT queries are supported");
    }

    @Test
    void rowNumberWindowFunctionIsRejected() {
        String sql = "SELECT col0, ROW_NUMBER() OVER (ORDER BY col0) FROM data";

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Window functions")
                .hasMessageContaining("OVER")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Test
    void rankWindowFunctionWithPartitionByIsRejected() {
        String sql = "SELECT col0, RANK() OVER (PARTITION BY col0 ORDER BY col0) FROM data";

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Window functions")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Test
    void distinctWithoutGroupByIsRejected() {
        String sql = "SELECT DISTINCT col0 FROM data";

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("DISTINCT")
                .hasMessageContaining("GROUP BY")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Test
    void distinctWithMultipleColumnsWithoutGroupByIsRejected() {
        String sql = "SELECT DISTINCT col0, col1 FROM data";

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("DISTINCT")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Test
    void distinctWithWhereButWithoutGroupByIsRejected() {
        String sql = "SELECT DISTINCT col0 FROM data WHERE col0 > 10";

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("DISTINCT")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Test
    void subqueryInFromIsRejected() {
        String sql = "SELECT * FROM (SELECT col0 FROM data) AS subquery";

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Subqueries")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Test
    void subqueryInWhereIsRejected() {
        String sql = "SELECT col0 FROM data WHERE col0 IN (SELECT col0 FROM data WHERE col0 > 10)";

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Subqueries")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Test
    void subqueryInSelectIsRejected() {
        String sql = "SELECT col0, (SELECT COUNT(*) FROM data) AS cnt FROM data";

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Subqueries")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Test
    void havingClauseIsRejected() {
        String sql = """
                SELECT col0, COUNT(*)
                FROM data
                GROUP BY col0
                HAVING COUNT(*) > 5
                """;

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("not supported");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT SUM(col0) * 2 FROM data",
            "SELECT SUM(col0) * 2 AS total FROM data GROUP BY col1",
            "SELECT col1, COUNT(*) + 1 FROM data GROUP BY col1",
            "SELECT MAX(col0) - MIN(col0) AS spread FROM data"
    })
    void arithmeticOnAggregateIsRejected(String sql) {
        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(NonParallelizableException.class)
                .hasMessageContaining("Arithmetic on aggregate functions")
                .hasMessageContaining("not supported in distributed mode");
    }

    @Test
    void plainColumnGroupByIsAllowed() {
        String sql = """
                SELECT col0, col1, COUNT(*)
                FROM data
                GROUP BY col0, col1
                """;

        assertThatCode(() -> validator.validate(sql, schema)).doesNotThrowAnyException();
    }
}
