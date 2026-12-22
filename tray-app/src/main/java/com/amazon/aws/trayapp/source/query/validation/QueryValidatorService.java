package com.amazon.aws.trayapp.source.query.validation;

import com.amazon.aws.trayapp.source.query.exception.InvalidSqlException;
import com.amazon.aws.trayapp.source.query.exception.NonParallelizableException;
import com.amazon.aws.trayapp.source.schema.ColumnDefinition;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import com.amazon.aws.trayapp.source.schema.SchemaValidationException;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.AnalyticExpression;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Validates SQL queries for syntax correctness and parallelizability.
 * Uses DuckDB JDBC for syntax validation and JSqlParser for construct detection.
 */
@Service
public class QueryValidatorService {

    private static final Logger log = LoggerFactory.getLogger(QueryValidatorService.class);
    private static final Set<String> SPLITTABLE_AGGREGATES = Set.of("COUNT", "SUM", "AVG", "MIN", "MAX");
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
        rejectAnythingThePlannerWouldDrop(select.getPlainSelect());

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

        if (plainSelect.getWithItemsList() != null) {
            throw new NonParallelizableException("WITH clauses (CTEs) are not supported in distributed mode");
        }
        if (plainSelect.getLimit() != null) {
            throw new NonParallelizableException("LIMIT is not supported in distributed mode");
        }
        if (plainSelect.getOffset() != null) {
            throw new NonParallelizableException("OFFSET is not supported in distributed mode");
        }
        if (plainSelect.getFetch() != null) {
            throw new NonParallelizableException("FETCH FIRST is not supported in distributed mode");
        }
        if (containsWindowFunction(plainSelect)) {
            throw new NonParallelizableException("Window functions (OVER clause) are not supported in distributed mode");
        }
        if (plainSelect.getDistinct() != null && plainSelect.getGroupBy() == null) {
            throw new NonParallelizableException("DISTINCT without GROUP BY is not supported in distributed mode");
        }
        if (plainSelect.getDistinct() != null && plainSelect.getDistinct().getOnSelectItems() != null) {
            throw new NonParallelizableException("DISTINCT ON is not supported in distributed mode");
        }
        if (containsSubquery(plainSelect)) {
            throw new NonParallelizableException("Subqueries are not supported in distributed mode");
        }
        if (plainSelect.getJoins() != null) {
            throw new NonParallelizableException("Joins are not supported in distributed mode");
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
        for (SelectItem<?> item : plainSelect.getSelectItems()) {
            validateAggregates(item.getExpression());
        }
    }

    /**
     * An aggregate has to be a select item of its own, and one that can be
     * merged from partial results.
     */
    private void validateAggregates(Expression expr) throws NonParallelizableException {
        if (expr instanceof AnalyticExpression) {
            throw new NonParallelizableException("FILTER on an aggregate is not supported in distributed mode: " + expr);
        }
        if (!ExpressionReferences.isAggregate(expr)) {
            if (ExpressionReferences.of(expr).hasAggregate()) {
                throw new NonParallelizableException(
                        "Arithmetic on aggregate functions and other expressions around them "
                        + "(e.g. SUM(x) * 2 or ROUND(SUM(x))) is not supported in distributed mode. "
                        + "Apply them in your application after receiving the aggregated result.");
            }
            return;
        }

        Function function = (Function) expr;
        String name = function.getName().toUpperCase(Locale.ROOT);
        if (!SPLITTABLE_AGGREGATES.contains(name)) {
            throw new NonParallelizableException(
                    name + " is not supported in distributed mode. Use COUNT, SUM, AVG, MIN or MAX.");
        }
        if (function.isDistinct()) {
            throw new NonParallelizableException("DISTINCT inside an aggregate is not supported in distributed mode, "
                    + "because values have to be compared across chunks: " + function);
        }
        if (!isPlainCall(function, name)) {
            throw new NonParallelizableException("This form of " + name
                    + " is not supported in distributed mode: " + function);
        }
    }

    /** True for {@code COUNT(*)} and {@code NAME(expression)} without any modifiers. */
    private boolean isPlainCall(Function function, String name) {
        Function plain = new Function();
        plain.setName(function.getName());
        plain.setParameters(function.getParameters());
        plain.setAllColumns(function.isAllColumns());
        if (!plain.toString().equals(function.toString())) {
            return false;
        }

        ExpressionList<?> parameters = function.getParameters();
        if (parameters == null || parameters.isEmpty() || parameters.get(0).toString().equals("*")) {
            return name.equals("COUNT");
        }
        return parameters.size() == 1 && !ExpressionReferences.of(parameters.get(0)).hasStar();
    }

    /**
     * The planner builds new queries from the parts it knows. If those parts do
     * not add up to the original query, something in it would be ignored and the
     * result would be wrong, so it is rejected here.
     */
    private void rejectAnythingThePlannerWouldDrop(PlainSelect original) throws NonParallelizableException {
        if (!(original.getFromItem() instanceof Table table)
                || !"data".equalsIgnoreCase(SqlIdentifierUtils.unquote(table.getFullyQualifiedName()))
                || (table.getAlias() != null && table.getAlias().getAliasColumns() != null)) {
            throw new NonParallelizableException("FROM has to be the table \"data\"");
        }

        PlainSelect known = new PlainSelect();
        known.setDistinct(original.getDistinct());
        known.setSelectItems(original.getSelectItems());
        known.setFromItem(new Table(table.getName()).withAlias(table.getAlias()));
        known.setWhere(original.getWhere());
        if (original.getGroupBy() != null) {
            known.setGroupByElement(new GroupByElement()
                    .withGroupByExpressions(original.getGroupBy().getGroupByExpressionList()));
        }
        known.setOrderByElements(original.getOrderByElements());

        if (!known.toString().equals(original.toString())) {
            throw new NonParallelizableException("Only SELECT, FROM data, WHERE, GROUP BY and ORDER BY "
                    + "are supported in distributed mode");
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
     * Checks FROM, JOIN, WHERE, ORDER BY and SELECT clauses for subqueries.
     */
    private boolean containsSubquery(PlainSelect plainSelect) {
        if (plainSelect.getFromItem() instanceof ParenthesedSelect) return true;
        if (plainSelect.getJoins() != null) {
            for (Join join : plainSelect.getJoins()) {
                if (join.getFromItem() instanceof ParenthesedSelect) return true;
            }
        }
        if (containsSubqueryInExpression(plainSelect.getWhere())) return true;
        if (plainSelect.getOrderByElements() != null) {
            for (OrderByElement element : plainSelect.getOrderByElements()) {
                if (containsSubqueryInExpression(element.getExpression())) return true;
            }
        }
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
