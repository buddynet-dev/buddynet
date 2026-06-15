package com.amazon.aws.tray_app.source.query.validation;

import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.query.exception.NonParallelizableException;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates SQL queries for syntax correctness and parallelizability.
 * Uses DuckDB JDBC for syntax validation and JSqlParser for construct detection.
 */
@Service
public class QueryValidatorService {

    private static final Logger log = LoggerFactory.getLogger(QueryValidatorService.class);
    private final AggregationTypeValidator aggregationTypeValidator = new AggregationTypeValidator();
    private final ComputedColumnValidator computedColumnValidator = new ComputedColumnValidator();
    private final ConcatColumnValidator concatColumnValidator = new ConcatColumnValidator();

    /**
     * Validates a SQL query for syntax correctness, distributed execution support,
     * and compatibility with the provided CSV schema.
     *
     * @param sql the SQL query to validate
     * @param schema the CSV schema containing column definitions
     * @throws InvalidSqlException if the SQL syntax is invalid
     * @throws NonParallelizableException if the query contains unsupported distributed constructs
     * @throws SchemaValidationException if the query references columns missing from the schema
     */
    public void validate(String sql, CsvSchema schema)
            throws InvalidSqlException, NonParallelizableException, SchemaValidationException {

        if (sql == null || sql.trim().isEmpty()) {
            throw new InvalidSqlException("SQL query cannot be null or empty", null);
        }

        log.debug("Validating SQL query: {}", truncate(sql, 200));

        Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(sql);
        } catch (JSQLParserException e) {
            throw new InvalidSqlException("SQL syntax error: " + e.getMessage(), e);
        }

        if (!(statement instanceof Select)) {
            throw new NonParallelizableException("Only SELECT queries are supported");
        }

        Select select = (Select) statement;
        detectNonParallelizable(select);
        aggregationTypeValidator.validate(select, schema);
        computedColumnValidator.validate(select, schema);
        concatColumnValidator.validate(select, schema);
        validateWithDuckDB(sql, schema);
        validateColumnReferences(select, schema);

        log.debug("SQL validation passed");
    }

    /**
     * Detects SQL constructs that cannot be safely split across workers.
     * In anticipation of a possible future local-only workflow extension, the error messages
     * contain 'in distributed mode' explicitly.
     */
    private void detectNonParallelizable(Select select) throws NonParallelizableException {
        PlainSelect plainSelect;
        if (select.getPlainSelect() != null) {
            plainSelect = select.getPlainSelect();
        } else {
            throw new NonParallelizableException("Only simple SELECT queries are supported (no UNION, INTERSECT, EXCEPT)");
        }

        if (plainSelect.getLimit() != null) {
            throw new NonParallelizableException("LIMIT is not supported in distributed mode");
        }
        if (plainSelect.getOffset() != null) {
            throw new NonParallelizableException("OFFSET is not supported in distributed mode");
        }
        if (containsWindowFunction(plainSelect)) {
            throw new NonParallelizableException("Window functions (OVER clause) are not supported in distributed mode");
        }
        if (plainSelect.getDistinct() != null && plainSelect.getGroupBy() == null) {
            throw new NonParallelizableException("DISTINCT without GROUP BY is not supported in distributed mode");
        }
        if (containsSubquery(plainSelect)) {
            throw new NonParallelizableException("Subqueries are not supported in distributed mode");
        }
        if (plainSelect.getHaving() != null) {
            throw new NonParallelizableException("HAVING clause is not supported in distributed mode.");
        }
        if (plainSelect.getGroupBy() != null
                && plainSelect.getGroupBy().getGroupByExpressionList() != null) {
            for (Object expr : plainSelect.getGroupBy().getGroupByExpressionList()) {
                if (!(expr instanceof Column)) {
                    throw new NonParallelizableException("GROUP BY is only supported on column references, not expressions.");
                }
            }
        }
    }

    /**
     * Checks SELECT expressions for window functions.
     */
    private boolean containsWindowFunction(PlainSelect plainSelect) {
        for (SelectItem<?> item : plainSelect.getSelectItems()) {
            if (item instanceof SelectItem) {
                Expression expr = ((SelectItem<?>) item).getExpression();
                if (containsWindowFunctionInExpression(expr)) return true;
            }
        }
        return false;
    }

    /**
     * Detects window functions in an expression.
     * JSqlParser 4.9 represents some OVER clauses through function metadata, so
     * the string check is kept as a fallback for parser shapes not covered here.
     */
    private boolean containsWindowFunctionInExpression(Expression expr) {
        if (expr == null) return false;
        if (expr instanceof Function) {
            Function func = (Function) expr;
            if (func.getKeep() != null) return true;
        }
        return expr.toString().toUpperCase().contains(" OVER ");
    }

    /**
     * Checks FROM, JOIN, WHERE, and SELECT clauses for subqueries.
     */
    private boolean containsSubquery(PlainSelect plainSelect) {
        if (plainSelect.getFromItem() instanceof ParenthesedSelect) return true;
        if (plainSelect.getJoins() != null) {
            for (Join join : plainSelect.getJoins()) {
                if (join.getFromItem() instanceof ParenthesedSelect) return true;
            }
        }
        if (containsSubqueryInExpression(plainSelect.getWhere())) return true;
        for (SelectItem<?> item : plainSelect.getSelectItems()) {
            if (item instanceof SelectItem) {
                if (containsSubqueryInExpression(((SelectItem<?>) item).getExpression())) return true;
            }
        }
        return false;
    }

    /**
     * Recursively checks an expression tree for subquery nodes.
     */
    private boolean containsSubqueryInExpression(Expression expr) {
        if (expr == null) return false;
        if (expr instanceof ParenthesedSelect) return true;
        if (expr instanceof InExpression) {
            InExpression inExpr = (InExpression) expr;
            Expression rightExpr = inExpr.getRightExpression();
            if (rightExpr instanceof ParenthesedSelect) return true;
        }
        if (expr instanceof Function) {
            Function func = (Function) expr;
            if (func.getParameters() != null) {
                ExpressionList<?> params = func.getParameters();
                if (params != null && params.getExpressions() != null) {
                    for (Expression param : params.getExpressions()) {
                        if (containsSubqueryInExpression(param)) return true;
                    }
                }
            }
        }
        SubqueryDetector detector = new SubqueryDetector();
        expr.accept(detector);
        return detector.hasSubquery();
    }

    /**
     * Validates SQL syntax and type compatibility by asking DuckDB to explain the query
     * against a temporary table matching the uploaded CSV schema.
     */
    private void validateWithDuckDB(String sql, CsvSchema schema) throws InvalidSqlException {
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createSchemaView(conn, schema);
            try (PreparedStatement stmt = conn.prepareStatement("EXPLAIN " + sql)) {
                stmt.executeQuery();
            }
        } catch (SQLException e) {
            throw new InvalidSqlException("SQL syntax error: " + e.getMessage(), e);
        }
    }

    /**
     * Creates a temporary DuckDB table named {@code data} with the CSV schema.
     */
    private void createSchemaView(Connection conn, CsvSchema schema) throws SQLException {
        StringBuilder createTable = new StringBuilder("CREATE TEMP TABLE data (");
        List<ColumnDefinition> columns = schema.columns();
        for (int i = 0; i < columns.size(); i++) {
            ColumnDefinition col = columns.get(i);
            if (i > 0) createTable.append(", ");
            createTable.append(escapeIdentifier(col.name())).append(" ").append(col.type());
        }
        createTable.append(")");
        try (java.sql.Statement stmt = conn.createStatement()) {
            stmt.execute(createTable.toString());
        }
    }

    /**
     * Validates that all referenced columns are present in the CSV schema
     * or are aliases defined within the SELECT clause (e.g., computed columns).
     */
    private void validateColumnReferences(Select select, CsvSchema schema) throws SchemaValidationException {
        Set<String> schemaColumns = new HashSet<>();
        for (ColumnDefinition col : schema.columns()) {
            schemaColumns.add(col.name().toLowerCase());
        }

        Set<String> selectAliases = extractSelectAliases(select);
        Set<String> validColumns = new HashSet<>(schemaColumns);
        validColumns.addAll(selectAliases);

        Set<String> referencedColumns = extractColumnReferences(select);
        for (String col : referencedColumns) {
            if (!validColumns.contains(col.toLowerCase())) {
                throw new SchemaValidationException(
                    String.format("Column '%s' not found in schema. Available columns: %s", col, schemaColumns));
            }
        }
    }

    /**
     * Extracts alias names defined in the SELECT clause (e.g., from computed column expressions).
     */
    private Set<String> extractSelectAliases(Select select) {
        Set<String> aliases = new HashSet<>();
        PlainSelect plainSelect = select.getPlainSelect();
        if (plainSelect == null) return aliases;

        for (SelectItem<?> item : plainSelect.getSelectItems()) {
            if (item.getAlias() != null && item.getAlias().getName() != null) {
                String aliasName = SqlIdentifierUtils.normalizeColumnName(item.getAlias().getName());
                aliases.add(aliasName.toLowerCase());
            }
        }
        return aliases;
    }

    /**
     * Extracts column references from SELECT, WHERE, GROUP BY, and ORDER BY clauses.
     */
    private Set<String> extractColumnReferences(Select select) {
        Set<String> columns = new HashSet<>();
        PlainSelect plainSelect = select.getPlainSelect();
        if (plainSelect == null) return columns;

        for (SelectItem<?> item : plainSelect.getSelectItems()) {
            if (item instanceof SelectItem) {
                extractColumnsFromExpression(((SelectItem<?>) item).getExpression(), columns);
            }
        }
        if (plainSelect.getWhere() != null) {
            extractColumnsFromExpression(plainSelect.getWhere(), columns);
        }
        if (plainSelect.getGroupBy() != null && plainSelect.getGroupBy().getGroupByExpressionList() != null) {
            for (Object exprObj : plainSelect.getGroupBy().getGroupByExpressionList().getExpressions()) {
                if (exprObj instanceof Expression) extractColumnsFromExpression((Expression) exprObj, columns);
            }
        }
        if (plainSelect.getOrderByElements() != null) {
            for (OrderByElement orderBy : plainSelect.getOrderByElements()) {
                extractColumnsFromExpression(orderBy.getExpression(), columns);
            }
        }
        return columns;
    }

    /**
     * Recursively extracts column names from expressions commonly used in query clauses.
     */
    private void extractColumnsFromExpression(Expression expr, Set<String> columns) {
        if (expr == null) return;
        if (expr instanceof Column) {
            columns.add(SqlIdentifierUtils.normalizeColumnName(((Column) expr).getColumnName()));
        } else if (expr instanceof Function) {
            Function func = (Function) expr;
            if (func.getParameters() != null) {
                ExpressionList<?> params = func.getParameters();
                if (params != null && params.getExpressions() != null) {
                    for (Expression param : params.getExpressions()) {
                        extractColumnsFromExpression(param, columns);
                    }
                }
            }
        }
    }

    /**
     * Escapes identifiers that DuckDB would otherwise parse as reserved words or invalid names.
     */
    private String escapeIdentifier(String identifier) {
        if (needsEscaping(identifier)) {
            return "\"" + identifier.replace("\"", "\"\"") + "\"";
        }
        return identifier;
    }

    private boolean needsEscaping(String identifier) {
        String upper = identifier.toUpperCase();
        return isReservedWord(upper) || containsSpecialChars(identifier);
    }

    private boolean isReservedWord(String word) {
        Set<String> reserved = Set.of(
                "SELECT", "FROM", "WHERE", "GROUP", "ORDER", "BY", "AS", "AND", "OR", "NOT",
                "IN", "LIKE", "BETWEEN", "IS", "NULL", "TRUE", "FALSE", "DISTINCT", "LIMIT",
                "OFFSET", "JOIN", "LEFT", "RIGHT", "INNER", "OUTER", "ON", "USING", "UNION",
                "INTERSECT", "EXCEPT", "HAVING", "CASE", "WHEN", "THEN", "ELSE", "END"
        );
        return reserved.contains(word);
    }

    private boolean containsSpecialChars(String identifier) {
        return !identifier.matches("[a-zA-Z_][a-zA-Z0-9_]*");
    }

    private String truncate(String str, int maxLength) {
        if (str == null || str.length() <= maxLength) return str;
        return str.substring(0, maxLength) + "...";
    }
}
