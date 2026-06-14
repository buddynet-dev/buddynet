package com.amazon.aws.tray_app.source.query.validation;

import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import net.sf.jsqlparser.expression.BinaryExpression;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.operators.arithmetic.*;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Validates computed column expressions in SELECT clauses. Checks that:
 * <ul>
 *   <li>Referenced columns exist in the schema</li>
 *   <li>Referenced columns are numeric types</li>
 *   <li>Output column aliases do not conflict with existing schema columns</li>
 * </ul>
 */
class ComputedColumnValidator {

    private static final Set<String> NUMERIC_TYPES = Set.of(
            "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "HUGEINT",
            "UTINYINT", "USMALLINT", "UINTEGER", "UBIGINT",
            "FLOAT", "REAL", "DOUBLE"
    );

    void validate(Select select, CsvSchema schema) throws SchemaValidationException {
        PlainSelect plainSelect = select.getPlainSelect();
        if (plainSelect == null) return;

        Map<String, ColumnDefinition> columnsByName = new java.util.HashMap<>(schema.columns().stream()
                .collect(Collectors.toMap(
                        col -> col.name().toLowerCase(Locale.ROOT),
                        col -> col,
                        (existing, ignored) -> existing
                )));

        Set<String> schemaColumnNames = schema.columns().stream()
                .map(col -> col.name().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());

        for (SelectItem<?> item : plainSelect.getSelectItems()) {
            Expression expr = item.getExpression();
            if (isArithmeticExpression(expr)) {
                validateArithmeticColumns(expr, columnsByName);
                validateOutputColumnAlias(item, schemaColumnNames);

                // Register this computed column's alias so subsequent expressions can reference it.
                // DuckDB allows referencing earlier aliases in the same SELECT clause.
                if (item.getAlias() != null && item.getAlias().getName() != null) {
                    String alias = SqlIdentifierUtils.normalizeColumnName(item.getAlias().getName())
                            .toLowerCase(Locale.ROOT);
                    columnsByName.put(alias, new ColumnDefinition(item.getAlias().getName(), "DOUBLE"));
                }
            }
        }
    }

    private boolean isArithmeticExpression(Expression expr) {
        if (expr == null) return false;
        return expr instanceof Addition
                || expr instanceof Subtraction
                || expr instanceof Multiplication
                || expr instanceof Division;
    }

    private void validateArithmeticColumns(Expression expr, Map<String, ColumnDefinition> columnsByName)
            throws SchemaValidationException {
        if (expr instanceof BinaryExpression binaryExpr) {
            Expression left = binaryExpr.getLeftExpression();
            Expression right = binaryExpr.getRightExpression();

            validateOperand(left, columnsByName);
            validateOperand(right, columnsByName);
        }
    }

    private void validateOperand(Expression expr, Map<String, ColumnDefinition> columnsByName)
            throws SchemaValidationException {
        if (expr instanceof Column column) {
            String columnName = SqlIdentifierUtils.normalizeColumnName(column.getColumnName());
            String normalizedName = columnName.toLowerCase(Locale.ROOT);

            ColumnDefinition colDef = columnsByName.get(normalizedName);
            if (colDef == null) {
                throw new SchemaValidationException(
                        String.format("Computed column references missing column '%s'. Available columns: %s",
                                columnName, columnsByName.keySet()));
            }

            if (!isNumericType(colDef.type())) {
                throw new SchemaValidationException(
                        String.format("Computed column references non-numeric column '%s' (type: %s). "
                                + "Only numeric columns can be used in arithmetic operations.",
                                colDef.name(), colDef.type()));
            }
        } else if (expr instanceof Function) {
            // Functions like NULLIF are allowed (used for division safety)
            return;
        } else if (isArithmeticExpression(expr)) {
            // Nested arithmetic — validate recursively
            validateArithmeticColumns(expr, columnsByName);
        }
        // Numeric literals and other constant expressions are acceptable
    }

    private void validateOutputColumnAlias(SelectItem<?> item, Set<String> schemaColumnNames)
            throws SchemaValidationException {
        if (item.getAlias() == null) return;

        String aliasName = item.getAlias().getName();
        String normalizedAlias = SqlIdentifierUtils.normalizeColumnName(aliasName).toLowerCase(Locale.ROOT);

        if (schemaColumnNames.contains(normalizedAlias)) {
            throw new SchemaValidationException(
                    String.format("Computed column output name '%s' conflicts with an existing schema column. "
                            + "Choose a different output column name.", aliasName));
        }
    }

    private boolean isNumericType(String type) {
        String normalizedType = type.toUpperCase(Locale.ROOT);
        return normalizedType.startsWith("DECIMAL")
                || normalizedType.startsWith("NUMERIC")
                || NUMERIC_TYPES.contains(normalizedType);
    }
}
