package com.amazon.aws.trayapp.source.query.validation;

import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.TrimFunction;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.AllTableColumns;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the columns, stars and aggregate functions used anywhere inside an
 * expression.
 */
public final class ExpressionReferences extends ExpressionVisitorAdapter {

    private static final Pattern STRING_LITERAL = Pattern.compile("'(?:[^']|'')*'");
    private static final Pattern FUNCTION_CALL = Pattern.compile("(\\w+)\"?\\s*\\(");

    private final Set<String> columns = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private boolean aggregate;
    private boolean star;

    private ExpressionReferences() {
    }

    public static ExpressionReferences of(Expression expression) {
        ExpressionReferences references = new ExpressionReferences();
        if (expression != null) {
            expression.accept(references);
            references.aggregate = callsAggregate(expression.toString());
        }
        return references;
    }

    /** True for every aggregate DuckDB knows, not only the ones the planner can split. */
    public static boolean isAggregate(Expression expression) {
        return expression instanceof Function function
                && function.getName() != null
                && AggregateNames.ALL.contains(SqlIdentifierUtils.unquote(function.getName()));
    }

    /**
     * Searches the text rather than the syntax tree, because the parser has
     * several node types that its visitor does not look into.
     */
    private static boolean callsAggregate(String sql) {
        Matcher call = FUNCTION_CALL.matcher(STRING_LITERAL.matcher(sql).replaceAll("''"));
        while (call.find()) {
            if (AggregateNames.ALL.contains(call.group(1))) {
                return true;
            }
        }
        return false;
    }

    public boolean hasAggregate() {
        return aggregate;
    }

    /** True for {@code *}, {@code t.*} and {@code COLUMNS(...)}, which expand to a list of columns. */
    public boolean hasStar() {
        return star;
    }

    /** True if the expression can be evaluated with nothing but the given columns. */
    public boolean usesOnly(Set<String> available) {
        return !aggregate && !star && available.containsAll(columns);
    }

    @Override
    public void visit(Column column) {
        columns.add(SqlIdentifierUtils.unquote(column.getColumnName()));
    }

    @Override
    public void visit(Function function) {
        star |= "COLUMNS".equalsIgnoreCase(function.getName());
        super.visit(function);
    }

    /** The base class does not look inside TRIM. */
    @Override
    public void visit(TrimFunction trim) {
        if (trim.getExpression() != null) {
            trim.getExpression().accept(this);
        }
    }

    @Override
    public void visit(AllColumns allColumns) {
        star = true;
    }

    @Override
    public void visit(AllTableColumns allTableColumns) {
        star = true;
    }

    /** Loaded on first use, because asking DuckDB takes a few milliseconds. */
    private static final class AggregateNames {

        private static final Set<String> ALL = load();

        private static Set<String> load() {
            Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            // Built-in macros that expand to an aggregate but are not listed as one.
            names.addAll(Set.of("geomean", "wavg", "weighted_avg", "json_group_array", "json_group_object"));
            try (Connection conn = DriverManager.getConnection("jdbc:duckdb:");
                 Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery("SELECT DISTINCT function_name FROM duckdb_functions() "
                         + "WHERE function_type = 'aggregate'")) {
                while (rs.next()) {
                    names.add(rs.getString(1));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("Could not list DuckDB's aggregate functions", e);
            }
            return names;
        }
    }
}
