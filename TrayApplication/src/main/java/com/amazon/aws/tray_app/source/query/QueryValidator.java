package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.query.dto.ColumnDefinition;
import com.amazon.aws.tray_app.source.query.dto.CsvSchema;
import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.query.exception.NonParallelizableException;
import com.amazon.aws.tray_app.source.query.exception.SchemaValidationException;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.sql.*;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates SQL queries for syntax correctness and parallelizability.
 * Uses DuckDB JDBC for syntax validation and JSqlParser for construct detection.
 */
@Component
public class QueryValidator {
    
    private static final Logger log = LoggerFactory.getLogger(QueryValidator.class);
    
    /**
     * Validates a SQL query for syntax correctness and parallelizability.
     * 
     * @param sql the SQL query to validate
     * @param schema the CSV schema containing column definitions
     * @throws InvalidSqlException if the SQL syntax is invalid
     * @throws NonParallelizableException if the query contains non-parallelizable constructs
     * @throws SchemaValidationException if the query references invalid columns
     */
    public void validate(String sql, CsvSchema schema) 
            throws InvalidSqlException, NonParallelizableException, SchemaValidationException {
        
        // Check for null or empty query
        if (sql == null || sql.trim().isEmpty()) {
            throw new InvalidSqlException("SQL query cannot be null or empty", null);
        }
        
        log.debug("Validating SQL query: {}", truncate(sql, 200));
        
        // Parse with JSqlParser first for construct detection
        Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(sql);
        } catch (JSQLParserException e) {
            throw new InvalidSqlException("SQL syntax error: " + e.getMessage(), e);
        }
        
        // Ensure it's a SELECT statement
        if (!(statement instanceof Select)) {
            throw new NonParallelizableException("Only SELECT queries are supported");
        }
        
        Select select = (Select) statement;
        
        // Detect non-parallelizable constructs
        detectNonParallelizable(select);
        
        // Validate with DuckDB
        validateWithDuckDB(sql, schema);
        
        // Validate column references against schema
        validateColumnReferences(select, schema);
        
        log.debug("SQL validation passed");
    }
    
    /**
     * Detects non-parallelizable constructs in the query.
     */
    private void detectNonParallelizable(Select select) throws NonParallelizableException {
        PlainSelect plainSelect;
        
        if (select.getPlainSelect() != null) {
            plainSelect = select.getPlainSelect();
        } else {
            throw new NonParallelizableException("Only simple SELECT queries are supported (no UNION, INTERSECT, EXCEPT)");
        }
        
        // Check for LIMIT/OFFSET
        if (plainSelect.getLimit() != null) {
            throw new NonParallelizableException("LIMIT is not supported in distributed mode");
        }
        
        if (plainSelect.getOffset() != null) {
            throw new NonParallelizableException("OFFSET is not supported in distributed mode");
        }
        
        // Check for window functions
        if (containsWindowFunction(plainSelect)) {
            throw new NonParallelizableException("Window functions (OVER clause) are not supported in distributed mode");
        }
        
        // Check for DISTINCT without GROUP BY
        if (plainSelect.getDistinct() != null && plainSelect.getGroupBy() == null) {
            throw new NonParallelizableException("DISTINCT without GROUP BY is not supported in distributed mode");
        }
        
        // Check for subqueries
        if (containsSubquery(plainSelect)) {
            throw new NonParallelizableException("Subqueries are not supported in distributed mode");
        }
    }
    
    /**
     * Checks if the query contains window functions.
     */
    private boolean containsWindowFunction(PlainSelect plainSelect) {
        for (SelectItem<?> item : plainSelect.getSelectItems()) {
            if (item instanceof SelectItem) {
                Expression expr = ((SelectItem<?>) item).getExpression();
                if (containsWindowFunctionInExpression(expr)) {
                    return true;
                }
            }
        }
        return false;
    }
    
    /**
     * Recursively checks if an expression contains a window function.
     */
    private boolean containsWindowFunctionInExpression(Expression expr) {
        if (expr == null) {
            return false;
        }
        
        // Check if it's a function with window specification
        if (expr instanceof Function) {
            Function func = (Function) expr;
            // Check for window specification (OVER clause)
            // JSqlParser 4.9 uses getKeep() for window functions
            if (func.getKeep() != null) {
                return true;
            }
        }
        
        // Check nested expressions
        // This is a simplified check - a full implementation would traverse the entire expression tree
        String exprStr = expr.toString().toUpperCase();
        return exprStr.contains(" OVER ");
    }
    
    /**
     * Checks if the query contains subqueries.
     */
    private boolean containsSubquery(PlainSelect plainSelect) {
        // Check FROM clause for subqueries
        FromItem fromItem = plainSelect.getFromItem();
        if (fromItem instanceof ParenthesedSelect) {
            return true;
        }
        
        // Check JOINs for subqueries
        if (plainSelect.getJoins() != null) {
            for (Join join : plainSelect.getJoins()) {
                if (join.getFromItem() instanceof ParenthesedSelect) {
                    return true;
                }
            }
        }
        
        // Check WHERE clause for subqueries
        if (containsSubqueryInExpression(plainSelect.getWhere())) {
            return true;
        }
        
        // Check SELECT items for subqueries
        for (SelectItem<?> item : plainSelect.getSelectItems()) {
            if (item instanceof SelectItem) {
                Expression expr = ((SelectItem<?>) item).getExpression();
                if (containsSubqueryInExpression(expr)) {
                    return true;
                }
            }
        }
        
        return false;
    }
    
    /**
     * Recursively checks if an expression contains a subquery.
     * Traverses the expression tree to detect ParenthesedSelect nodes.
     */
    private boolean containsSubqueryInExpression(Expression expr) {
        if (expr == null) {
            return false;
        }
        
        // Direct check: is this expression itself a subquery?
        if (expr instanceof ParenthesedSelect) {
            return true;
        }
        
        // Check IN expressions (e.g., col IN (SELECT ...))
        if (expr instanceof InExpression) {
            InExpression inExpr = (InExpression) expr;
            Expression rightExpr = inExpr.getRightExpression();
            if (rightExpr instanceof ParenthesedSelect) {
                return true;
            }
        }
        
        // For functions, check parameters
        if (expr instanceof Function) {
            Function func = (Function) expr;
            if (func.getParameters() != null) {
                ExpressionList<?> params = func.getParameters();
                if (params != null && params.getExpressions() != null) {
                    for (Expression param : params.getExpressions()) {
                        if (containsSubqueryInExpression(param)) {
                            return true;
                        }
                    }
                }
            }
        }
        
        // Use visitor for other complex expressions
        SubqueryDetector detector = new SubqueryDetector();
        expr.accept(detector);
        return detector.hasSubquery();
    }
    

    
    /**
     * Validates SQL syntax using DuckDB.
     */
    private void validateWithDuckDB(String sql, CsvSchema schema) throws InvalidSqlException {
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            // Create temporary schema view
            createSchemaView(conn, schema);
            
            // Use EXPLAIN to validate without executing
            try (PreparedStatement stmt = conn.prepareStatement("EXPLAIN " + sql)) {
                stmt.executeQuery();
            }
            
        } catch (SQLException e) {
            throw new InvalidSqlException("SQL syntax error: " + e.getMessage(), e);
        }
    }
    
    /**
     * Creates a temporary table in DuckDB with the CSV schema.
     */
    private void createSchemaView(Connection conn, CsvSchema schema) throws SQLException {
        StringBuilder createTable = new StringBuilder("CREATE TEMP TABLE data (");
        
        List<ColumnDefinition> columns = schema.columns();
        for (int i = 0; i < columns.size(); i++) {
            ColumnDefinition col = columns.get(i);
            if (i > 0) {
                createTable.append(", ");
            }
            createTable.append(escapeIdentifier(col.name()))
                       .append(" ")
                       .append(col.type());
        }
        
        createTable.append(")");
        
        try (java.sql.Statement stmt = conn.createStatement()) {
            stmt.execute(createTable.toString());
        }
    }
    
    /**
     * Validates that all column references in the query exist in the schema.
     */
    private void validateColumnReferences(Select select, CsvSchema schema) throws SchemaValidationException {
        Set<String> schemaColumns = new HashSet<>();
        for (ColumnDefinition col : schema.columns()) {
            schemaColumns.add(col.name().toLowerCase());
        }
        
        Set<String> referencedColumns = extractColumnReferences(select);
        
        for (String col : referencedColumns) {
            if (!schemaColumns.contains(col.toLowerCase())) {
                throw new SchemaValidationException(
                    String.format("Column '%s' not found in schema. Available columns: %s", 
                        col, schemaColumns)
                );
            }
        }
    }
    
    /**
     * Extracts all column references from the query.
     */
    private Set<String> extractColumnReferences(Select select) {
        Set<String> columns = new HashSet<>();
        PlainSelect plainSelect = select.getPlainSelect();
        
        if (plainSelect == null) {
            return columns;
        }
        
        // Extract from SELECT items
        for (SelectItem<?> item : plainSelect.getSelectItems()) {
            if (item instanceof SelectItem) {
                Expression expr = ((SelectItem<?>) item).getExpression();
                extractColumnsFromExpression(expr, columns);
            }
        }
        
        // Extract from WHERE clause
        if (plainSelect.getWhere() != null) {
            extractColumnsFromExpression(plainSelect.getWhere(), columns);
        }
        
        // Extract from GROUP BY
        if (plainSelect.getGroupBy() != null) {
            GroupByElement groupBy = plainSelect.getGroupBy();
            if (groupBy.getGroupByExpressionList() != null) {
                for (Object exprObj : groupBy.getGroupByExpressionList().getExpressions()) {
                    if (exprObj instanceof Expression) {
                        extractColumnsFromExpression((Expression) exprObj, columns);
                    }
                }
            }
        }
        
        // Extract from ORDER BY
        if (plainSelect.getOrderByElements() != null) {
            for (OrderByElement orderBy : plainSelect.getOrderByElements()) {
                extractColumnsFromExpression(orderBy.getExpression(), columns);
            }
        }
        
        return columns;
    }
    
    /**
     * Recursively extracts column names from an expression.
     */
    private void extractColumnsFromExpression(Expression expr, Set<String> columns) {
        if (expr == null) {
            return;
        }
        
        if (expr instanceof Column) {
            Column col = (Column) expr;
            columns.add(col.getColumnName());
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
        // Note: A full implementation would handle all expression types
        // For now, this covers the most common cases
    }
    
    /**
     * Escapes a SQL identifier (column or table name).
     */
    private String escapeIdentifier(String identifier) {
        // Escape with double quotes if needed
        if (needsEscaping(identifier)) {
            return "\"" + identifier.replace("\"", "\"\"") + "\"";
        }
        return identifier;
    }
    
    /**
     * Checks if an identifier needs escaping.
     */
    private boolean needsEscaping(String identifier) {
        // Check for reserved words or special characters
        String upper = identifier.toUpperCase();
        return isReservedWord(upper) || containsSpecialChars(identifier);
    }
    
    /**
     * Checks if a word is a SQL reserved word.
     */
    private boolean isReservedWord(String word) {
        Set<String> reserved = Set.of(
            "SELECT", "FROM", "WHERE", "GROUP", "ORDER", "BY", "AS", "AND", "OR", "NOT",
            "IN", "LIKE", "BETWEEN", "IS", "NULL", "TRUE", "FALSE", "DISTINCT", "LIMIT",
            "OFFSET", "JOIN", "LEFT", "RIGHT", "INNER", "OUTER", "ON", "USING", "UNION",
            "INTERSECT", "EXCEPT", "HAVING", "CASE", "WHEN", "THEN", "ELSE", "END"
        );
        return reserved.contains(word);
    }
    
    /**
     * Checks if an identifier contains special characters.
     */
    private boolean containsSpecialChars(String identifier) {
        return !identifier.matches("[a-zA-Z_][a-zA-Z0-9_]*");
    }
    
    /**
     * Truncates a string to a maximum length for logging.
     */
    private String truncate(String str, int maxLength) {
        if (str == null || str.length() <= maxLength) {
            return str;
        }
        return str.substring(0, maxLength) + "...";
    }
}
